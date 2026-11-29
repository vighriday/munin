package app.munin.core.ai.inference

import app.munin.core.ai.ondevice.AttemptOutcome
import app.munin.core.ai.ondevice.EngineKind
import app.munin.core.ai.ondevice.RoutingContext
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.model.SensitivityCategory
import app.munin.core.model.SensitivityLevel
import app.munin.core.routing.AiEngine
import app.munin.core.routing.AiLedger
import app.munin.core.routing.AiTask
import app.munin.core.routing.CloudState
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.LanguageDetector
import app.munin.core.routing.LedgerEntry
import app.munin.core.routing.LedgerEventKind
import app.munin.core.routing.LedgerFinish
import app.munin.core.routing.LedgerOutcome
import app.munin.core.routing.PayloadForm
import app.munin.core.routing.PrivacyMode
import app.munin.core.routing.PrivacyRouter
import app.munin.core.routing.ReasonCode
import app.munin.core.routing.Route
import app.munin.core.routing.RouteDecision
import app.munin.core.routing.RouteRequest
import app.munin.core.routing.SentPayload
import app.munin.core.routing.TextSensitivity
import app.munin.core.routing.TokenEstimator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Nothing was sent: the ledger couldn't record the request, the budget is spent, or the cloud is closed. */
private class NotSent(
    message: String,
) : Exception(message)

/** A model was asked and gave no usable answer. */
private class ModelCallFailed(
    message: String,
    /** The failure happened on the device with nothing sent, so the public text may still try the cloud. */
    val stayedOnDevice: Boolean,
    /** The model answered, but even after the repair turn its answer can't be used. */
    val invalidOutput: Boolean = false,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Every AI call in Munin comes through here. The privacy router decides, the matching Firebase AI Logic
 * model runs, the answer is validated with one repair turn, and the AI ledger records what ran, where,
 * why, and every request that may have left the phone, before it leaves. A model failure never throws:
 * the caller's deterministic fallback answers instead.
 */
@Singleton
class HybridInference
    @Inject
    internal constructor(
        private val specs: dagger.Lazy<TaskSpecs>,
        private val handles: ModelHandles,
        private val device: DeviceStateProvider,
        private val settings: InferenceSettings,
        private val budget: CloudBudget,
        private val pacer: CloudPacer,
        private val ledger: AiLedger,
        private val sensitivity: TextSensitivity,
        private val dispatchers: DispatcherProvider,
        private val clock: MuninClock,
        private val logger: MuninLogger,
    ) : InferenceRunner {
        /** Runs a task to completion. */
        override suspend fun <T : Any> run(request: InferenceRequest<T>): InferenceOutcome<T> =
            execute(request, onText = null)

        /**
         * Like [run], for a free-text task: [onText] receives the whole answer so far each time it grows. If
         * an engine fails partway and another takes over, the text starts again from the new engine's answer.
         */
        suspend fun stream(
            request: InferenceRequest<String>,
            onText: suspend (String) -> Unit,
        ): InferenceOutcome<String> = execute(request, onText)

        /** Where [request] would go right now, without running it or screening it. */
        override suspend fun preview(request: InferenceRequest<*>): RouteDecision =
            PrivacyRouter.route(routeRequest(request, spec(request.definition.task)))

        private suspend fun spec(task: AiTask): TaskSpec = withContext(dispatchers.io) { specs.get()[task] }

        private suspend fun <T : Any> execute(
            request: InferenceRequest<T>,
            onText: (suspend (String) -> Unit)?,
        ): InferenceOutcome<T> {
            val spec = spec(request.definition.task)
            val route = routeRequest(request, spec)
            return Call(request, spec, route, decide(request, route), onText).run()
        }

        private suspend fun routeRequest(
            request: InferenceRequest<*>,
            spec: TaskSpec,
        ): RouteRequest {
            val parts = request.vars.values
            val text = parts.joinToString("\n") { it.text }
            val category = sensitivity.classify(text)
            val origins = parts.map { it.origin } + listOfNotNull(DataOrigin.PIXELS.takeIf { request.image != null })
            val origin = if (origins.isEmpty()) spec.task.origin else DataOrigin.mostRestrictive(origins)
            val readable =
                textThatCouldLeave(request, origin, text).all { part ->
                    sensitivity.reads(part, LanguageDetector.detect(part).code)
                }
            val remote = settings.remote()
            return RouteRequest(
                task = spec.task,
                origin = origin,
                sensitivity = maxOf(request.storedSensitivity ?: SensitivityLevel.PUBLIC, category.level),
                // A match is a known answer in any language, and totals are Munin's own labels and numbers.
                // Otherwise a clean result counts only where the lexicons can actually read the text.
                sensitivityKnown =
                    category != SensitivityCategory.NONE || origin == DataOrigin.USER_AGGREGATE || readable,
                language = LanguageDetector.detect(text),
                estimatedTokens = TokenEstimator.estimate("${spec.system}\n$text"),
                device = device.current(),
                mode = settings.mode(),
                cloud = CloudState(settings.cloudConfigured, remote.cloudEnabled, budget.left()),
                nanoTokenBudget = remote.nanoInputTokenBudget,
                gemmaTokenBudget = remote.gemmaInputTokenBudget,
            )
        }

        /**
         * What the lexicons must be able to read before this request may be considered for the cloud. A
         * creator's text goes whole. A personal request can only ever go in its minimized form, so that is
         * what's judged, with the person's own words on their own: English card text beside a question in
         * another language doesn't vouch for it.
         */
        private fun textThatCouldLeave(
            request: InferenceRequest<*>,
            origin: DataOrigin,
            text: String,
        ): List<String> {
            if (origin == DataOrigin.CREATOR_TEXT) return listOf(text)
            val minimized = request.minimized.values
            val own = minimized.filter { it.origin == DataOrigin.USER_PRIVATE }.map { it.text }
            val creator =
                minimized
                    .filter { it.origin == DataOrigin.CREATOR_TEXT && it.text != MinimizedText.NO_HISTORY }
                    .joinToString("\n") { it.text }
            return if (creator.isEmpty()) own else own + creator
        }

        /** Routes the request. `SCREEN_FIRST` runs the on-device screen and routes again with its verdict. */
        private suspend fun decide(
            request: InferenceRequest<*>,
            route: RouteRequest,
        ): RouteDecision {
            val decision = PrivacyRouter.route(route)
            if (decision.route != Route.SCREEN_FIRST) return decision
            // A screen that can't answer leaves the request on the device.
            val level = screen(request, route)?.level ?: SensitivityLevel.PERSONAL
            return PrivacyRouter.route(
                route.copy(sensitivity = maxOf(route.sensitivity, level), sensitivityKnown = true),
            )
        }

        private suspend fun screen(
            request: InferenceRequest<*>,
            route: RouteRequest,
        ): SensitivityCategory? {
            val text = request.vars.values.joinToString("\n") { it.text }
            val spec = spec(AiTask.SENSITIVITY_SCREEN)
            val screening =
                InferenceRequest(
                    definition = AiTasks.sensitivityScreen,
                    vars = mapOf("text" to PrivateText.of(text)),
                    memoryId = request.memoryId,
                    fallback = { SensitivityVerdict(SensitivityCategory.PERSONAL, confidence = 0.0) },
                )
            val outcome =
                Call(
                    request = screening,
                    spec = spec,
                    route =
                        route.copy(
                            task = AiTask.SENSITIVITY_SCREEN,
                            estimatedTokens = TokenEstimator.estimate("${spec.system}\n$text"),
                        ),
                    decision =
                        RouteDecision(Route.ON_DEVICE_ONLY, PayloadForm.FULL, listOf(ReasonCode.SCREENED_ON_DEVICE)),
                    onText = null,
                ).run()
            return (outcome as? InferenceOutcome.Model)?.value?.category
        }

        /** An answer and what produced it. */
        private class Answer<T>(
            val value: T,
            val identity: Identity,
            val mode: ModelMode,
            val reasons: List<ReasonCode>,
        )

        /** One reply, with who produced it and why the request went there. */
        private class Sent<T>(
            val reply: ModelReply<T>,
            val identity: Identity,
            val mode: ModelMode,
            val reasons: List<ReasonCode>,
        )

        private data class Identity(
            val engine: AiEngine?,
            val modelId: String?,
        )

        /** Follows one streamed reply: the text so far, where it came from, and the caller's own failures. */
        private class StreamTracker(
            private val onText: suspend (String) -> Unit,
        ) {
            private val text = StringBuilder()
            private var callbackFailure: Throwable? = null

            var sawOnDevice = false
                private set

            suspend fun onChunk(chunk: ModelChunk) {
                if (chunk.onDevice) sawOnDevice = true
                text.append(chunk.text)
                try {
                    onText(text.toString())
                } catch (e: Exception) {
                    callbackFailure = e
                    throw e
                }
            }

            /** Coroutines may rethrow a copy with the original as its cause, so the chain is what's read. */
            fun raised(failure: Throwable): Boolean =
                callbackFailure != null &&
                    generateSequence(failure) { it.cause }.take(MAX_CAUSE_DEPTH).any { it === callbackFailure }
        }

        /** One request, from its routing decision to its outcome. */
        private inner class Call<T : Any>(
            private val request: InferenceRequest<T>,
            private val spec: TaskSpec,
            private val route: RouteRequest,
            private val decision: RouteDecision,
            private val onText: (suspend (String) -> Unit)?,
        ) {
            private val startedAt = nowMs()
            private var sentToCloud = false

            suspend fun run(): InferenceOutcome<T> =
                when (decision.route) {
                    Route.REFUSE ->
                        InferenceOutcome.Refused(closeWithoutModel(LedgerOutcome.REFUSED, decision.reasons, null))
                    Route.RULES -> byRules(decision.reasons)
                    Route.DEFER ->
                        InferenceOutcome.Deferred(
                            request.fallback(),
                            closeWithoutModel(LedgerOutcome.DEFERRED, decision.reasons, AiEngine.RULES),
                        )
                    Route.ON_DEVICE_ONLY, Route.PREFER_ON_DEVICE, Route.PREFER_IN_CLOUD, Route.ONLY_IN_CLOUD ->
                        byModel()
                    Route.SCREEN_FIRST -> error("The sensitivity screen always resolves to another route")
                }

            private suspend fun byRules(reasons: List<ReasonCode>): InferenceOutcome<T> =
                InferenceOutcome.Rules(
                    request.fallback(),
                    closeWithoutModel(LedgerOutcome.SERVED, reasons, AiEngine.RULES),
                )

            private suspend fun byModel(): InferenceOutcome<T> {
                val answer =
                    try {
                        when (decision.route) {
                            Route.ON_DEVICE_ONLY -> onDevice(DevicePrompt.of(spec, request.vars, request.image))
                            Route.ONLY_IN_CLOUD -> onlyInCloud(cloudPrompt())
                            Route.PREFER_IN_CLOUD -> preferInCloud(cloudPrompt())
                            else -> preferOnDevice(cloudPrompt())
                        }
                    } catch (e: NotSent) {
                        logger.w(TAG, "${spec.task}: not sent: ${e.message}")
                        return byRules(decision.reasons + ReasonCode.RULES_NO_MODEL)
                    } catch (e: ModelCallFailed) {
                        logger.w(TAG, "${spec.task}: no model answered: ${e.message}")
                        return byRules(decision.reasons + ReasonCode.RULES_NO_MODEL)
                    }
                return InferenceOutcome.Model(answer.value, receipt(answer))
            }

            private fun cloudPrompt(): CloudPrompt {
                val vars =
                    if (decision.payload == PayloadForm.MINIMIZED) request.vars + request.minimized else request.vars
                val safe =
                    vars.mapValues { (_, value) ->
                        value as? CloudText ?: throw NotSent("private text can't go to the cloud")
                    }
                return CloudPrompt.of(spec, safe)
            }

            /** On the device, with nothing sent. One row records the whole call, repair turn included. */
            private suspend fun onDevice(prompt: TaskPrompt): Answer<T> {
                val model =
                    try {
                        handles.onDevice(spec)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        throw ModelCallFailed("the on-device model could not start", stayedOnDevice = true, cause = e)
                    }
                val sent =
                    validated(prompt, { current, problem, bad -> current.repairedForDevice(problem, bad) }) { current ->
                        val routing = routingContext()
                        val reply = withContext(routing) { send(model, current, streamTracker()) }
                        Sent(reply, onDeviceIdentity(routing), model.mode, decision.reasons)
                    }
                ledger.record(
                    baseEntry(sent.mode, decision.reasons).copy(
                        outcome = LedgerOutcome.SERVED,
                        engine = sent.identity.engine,
                        modelId = sent.identity.modelId,
                        latencyMs = nowMs() - startedAt,
                    ),
                ) ?: logger.w(TAG, "${spec.task}: the ledger could not store an on-device call")
                return Answer(requireNotNull(sent.reply.value), sent.identity, sent.mode, decision.reasons)
            }

            private fun TaskPrompt.repairedForDevice(
                problem: String,
                badReply: String,
            ): TaskPrompt =
                when (this) {
                    is DevicePrompt -> repaired(problem, badReply)
                    is CloudPrompt -> repaired(problem, badReply)
                }

            private suspend fun onlyInCloud(prompt: CloudPrompt): Answer<T> {
                val model = openCloud { handles.onlyInCloud(spec) } ?: throw NotSent("the cloud is not available")
                return cloudAnswer(model, prompt, decision.reasons)
            }

            /**
             * The cloud first. The SDK turns to the device only when the phone is offline, so a cloud error
             * is handled here: this is public text, and the device may still answer it. An answer the model
             * gave but couldn't repair goes to the rules, as it does on the web.
             */
            private suspend fun preferInCloud(prompt: CloudPrompt): Answer<T> {
                val model = openCloud { handles.preferInCloud(spec) } ?: return onDevice(prompt)
                return try {
                    cloudAnswer(model, prompt, decision.reasons)
                } catch (e: NotSent) {
                    onDevice(prompt)
                } catch (e: ModelCallFailed) {
                    if (e.invalidOutput) throw e
                    onDevice(prompt)
                }
            }

            /**
             * The device first. The SDK already moves to the cloud when the device fails before answering.
             * It can't once a stream has started or when the device's answer is unusable, so Munin does it
             * then, because this mode only ever carries data the cloud may see.
             */
            private suspend fun preferOnDevice(prompt: CloudPrompt): Answer<T> {
                val model = openCloud { handles.preferOnDevice(spec) } ?: return onDevice(prompt)
                return try {
                    cloudAnswer(model, prompt, decision.reasons)
                } catch (e: NotSent) {
                    onDevice(prompt)
                } catch (e: ModelCallFailed) {
                    if (!e.stayedOnDevice || !cloudStillUsable()) throw e
                    val cloud = openCloud { handles.onlyInCloud(spec) } ?: throw e
                    cloudAnswer(cloud, prompt, listOf(ReasonCode.CLOUD_ON_DEVICE_FAILED))
                }
            }

            private suspend fun cloudStillUsable(): Boolean {
                val remote = settings.remote()
                return settings.mode() != PrivacyMode.SEALED &&
                    settings.cloudConfigured &&
                    remote.cloudEnabled &&
                    device.current().online &&
                    budget.left() > 0
            }

            private suspend fun <M> openCloud(open: suspend () -> M): M? =
                try {
                    open()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.w(TAG, "${spec.task}: the cloud could not start: ${e::class.java.simpleName}")
                    null
                }

            private suspend fun cloudAnswer(
                model: ModelHandle<CloudPrompt>,
                prompt: CloudPrompt,
                reasons: List<ReasonCode>,
            ): Answer<T> {
                val sent =
                    validated(prompt, { current, problem, bad -> current.repaired(problem, bad) }) { current ->
                        flight(model, current, reasons)
                    }
                return Answer(requireNotNull(sent.reply.value), sent.identity, sent.mode, sent.reasons)
            }

            /**
             * Sends one request that may leave the phone. Its row, with the exact text, is stored first, and
             * a request the ledger can't record is not made. When an on-device engine answered after all, the
             * row stops counting as sent and the request is given back to the budget.
             */
            private suspend fun flight(
                model: ModelHandle<CloudPrompt>,
                prompt: CloudPrompt,
                reasons: List<ReasonCode>,
            ): Sent<T> {
                // Wait for a turn first, so a burst stays inside the per-minute quota.
                pacer.awaitTurn()
                val reservation = budget.tryReserve() ?: throw NotSent("the daily cloud budget is spent")
                val rowId = writeAhead(model, prompt, reasons, reservation)
                val routing = routingContext()
                val stream = streamTracker()
                val sentAt = nowMs()
                val close: suspend (LedgerOutcome, Boolean, List<ReasonCode>) -> Identity = { outcome, stayed, why ->
                    closeFlight(rowId, reservation, model, routing, outcome, stayed, why, sentAt)
                }
                val reply =
                    try {
                        withContext(routing) { send(model, prompt, stream) }
                    } catch (e: CancellationException) {
                        close(LedgerOutcome.FAILED, stream?.sawOnDevice == true, reasons)
                        throw e
                    } catch (e: ModelCallFailed) {
                        close(LedgerOutcome.FAILED, e.stayedOnDevice, reasons)
                        throw e
                    } catch (e: Exception) {
                        // The caller's own text callback failed.
                        close(LedgerOutcome.FAILED, stream?.sawOnDevice == true, reasons)
                        throw e
                    }
                val why = if (reply.onDevice) reasons else cloudReasons(model.mode, routing, reasons)
                val valid = request.definition.check(reply.value) is TaskCheck.Valid
                val outcome = if (valid) LedgerOutcome.SERVED else LedgerOutcome.FAILED
                return Sent(reply, close(outcome, reply.onDevice, why), model.mode, why)
            }

            /**
             * When `PREFER_ON_DEVICE` was answered by the cloud, the bridge's trace says why: an engine was
             * tried and failed, or none could run.
             */
            private fun cloudReasons(
                mode: ModelMode,
                routing: RoutingContext,
                reasons: List<ReasonCode>,
            ): List<ReasonCode> =
                when {
                    mode != ModelMode.PREFER_ON_DEVICE -> reasons
                    routing.trace.any { it.outcome != AttemptOutcome.SERVED } ->
                        listOf(ReasonCode.CLOUD_ON_DEVICE_FAILED)
                    else -> listOf(ReasonCode.CLOUD_NO_ON_DEVICE_MODEL)
                }

            private suspend fun writeAhead(
                model: ModelHandle<CloudPrompt>,
                prompt: CloudPrompt,
                reasons: List<ReasonCode>,
                reservation: CloudBudget.Reservation,
            ): Long {
                val rowId =
                    try {
                        ledger.record(
                            baseEntry(model.mode, reasons).copy(
                                destination = AI_LOGIC_HOST,
                                outcome = LedgerOutcome.REQUESTED,
                                modelId = model.modelName,
                                estimatedTokens = TokenEstimator.estimate(prompt.sentText),
                                sent = SentPayload(prompt.sentText),
                            ),
                        )
                    } catch (e: CancellationException) {
                        withContext(NonCancellable) { budget.release(reservation) }
                        throw e
                    }
                if (rowId == null) {
                    budget.release(reservation)
                    throw NotSent("the ledger could not record the request")
                }
                return rowId
            }

            /** Completes a flight's row, even if the call was cancelled, because the row must stay true. */
            private suspend fun closeFlight(
                rowId: Long,
                reservation: CloudBudget.Reservation,
                model: ModelHandle<CloudPrompt>,
                routing: RoutingContext,
                outcome: LedgerOutcome,
                stayedOnDevice: Boolean,
                reasons: List<ReasonCode>,
                sentAt: Long,
            ): Identity =
                withContext(NonCancellable) {
                    if (stayedOnDevice) budget.release(reservation) else sentToCloud = true
                    val identity =
                        if (stayedOnDevice) onDeviceIdentity(routing) else Identity(AiEngine.CLOUD, model.modelName)
                    val stored =
                        ledger.finish(
                            rowId,
                            LedgerFinish(
                                outcome = outcome,
                                engine = identity.engine,
                                modelId = identity.modelId,
                                inferenceMode = model.mode.name,
                                reasons = reasons,
                                latencyMs = nowMs() - sentAt,
                                stayedOnDevice = stayedOnDevice,
                            ),
                        )
                    if (!stored) logger.w(TAG, "${spec.task}: the ledger could not complete row $rowId")
                    identity
                }

            /** Sends once and checks the reply; an unusable reply gets exactly one repair turn. */
            private suspend fun <P : TaskPrompt> validated(
                prompt: P,
                repaired: (P, String, String) -> P,
                send: suspend (P) -> Sent<T>,
            ): Sent<T> {
                val first = send(prompt)
                val problem =
                    when (val check = request.definition.check(first.reply.value)) {
                        is TaskCheck.Valid -> return first.with(check.value)
                        is TaskCheck.Invalid -> check.problem
                    }
                if (isStreaming) {
                    throw ModelCallFailed(problem, stayedOnDevice = first.reply.onDevice, invalidOutput = true)
                }
                val second = send(repaired(prompt, problem, first.reply.text))
                return when (val check = request.definition.check(second.reply.value)) {
                    is TaskCheck.Valid -> second.with(check.value)
                    is TaskCheck.Invalid ->
                        throw ModelCallFailed(
                            "invalid output after repair: ${check.problem}",
                            stayedOnDevice = second.reply.onDevice,
                            invalidOutput = true,
                        )
                }
            }

            private fun Sent<T>.with(value: T) =
                Sent(ModelReply(value, reply.text, reply.onDevice), identity, mode, reasons)

            private val isStreaming: Boolean get() = onText != null && request.definition is TextTask

            private fun streamTracker(): StreamTracker? = onText?.takeIf { isStreaming }?.let(::StreamTracker)

            /** One SDK call, bounded by its deadline, with every failure turned into [ModelCallFailed]. */
            private suspend fun <P : TaskPrompt> send(
                model: ModelHandle<P>,
                prompt: P,
                stream: StreamTracker?,
            ): ModelReply<T> {
                val stayed = { stream?.sawOnDevice == true }
                return try {
                    withTimeout(model.mode.deadlineMs) {
                        request.definition.ask(model, prompt, stream?.let { it::onChunk })
                    }
                } catch (e: TimeoutCancellationException) {
                    // A deadline of the caller's own is the caller's to handle.
                    currentCoroutineContext().ensureActive()
                    throw ModelCallFailed("no reply within the deadline", stayed(), cause = e)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (stream?.raised(e) == true) throw e
                    currentCoroutineContext().ensureActive()
                    e.wrappedCancellation()?.let { throw it }
                    throw ModelCallFailed(e::class.java.simpleName, stayed(), cause = e)
                }
            }

            /**
             * A cancellation the SDK wrapped in its own exception. An engine's own deadline isn't one: that
             * is a call that failed, and the fallback still answers it.
             */
            private fun Throwable.wrappedCancellation(): CancellationException? =
                generateSequence(this) { it.cause }
                    .take(MAX_CAUSE_DEPTH)
                    .filterIsInstance<CancellationException>()
                    .firstOrNull { it !is TimeoutCancellationException }

            private fun routingContext() = RoutingContext(UUID.randomUUID().toString(), route.language)

            /** The engine comes from the bridge's trace, because `generateObject` names no real model. */
            private fun onDeviceIdentity(routing: RoutingContext): Identity {
                val attempt = routing.served ?: routing.trace.lastOrNull() ?: return Identity(null, null)
                return Identity(attempt.engine.aiEngine, attempt.modelId)
            }

            private val EngineKind.aiEngine: AiEngine get() = if (isNano) AiEngine.NANO else AiEngine.GEMMA

            private fun baseEntry(
                mode: ModelMode,
                reasons: List<ReasonCode>,
            ) = LedgerEntry(
                kind = LedgerEventKind.AI_CALL,
                task = spec.task,
                route = decision.route,
                inferenceMode = mode.name,
                reasons = reasons,
                estimatedTokens = route.estimatedTokens,
                origin = route.origin,
                memoryId = request.memoryId,
            )

            /** Records a call no model answered. The answer doesn't depend on the row being stored. */
            private suspend fun closeWithoutModel(
                outcome: LedgerOutcome,
                reasons: List<ReasonCode>,
                engine: AiEngine?,
            ): InferenceReceipt {
                val latency = nowMs() - startedAt
                val modelId = RULES_MODEL_ID.takeIf { engine == AiEngine.RULES }
                val stored =
                    ledger.record(
                        LedgerEntry(
                            kind = LedgerEventKind.AI_CALL,
                            outcome = outcome,
                            task = spec.task,
                            route = decision.route,
                            engine = engine,
                            modelId = modelId,
                            reasons = reasons,
                            latencyMs = latency,
                            estimatedTokens = route.estimatedTokens,
                            origin = route.origin,
                            memoryId = request.memoryId,
                        ),
                    )
                if (stored == null) logger.w(TAG, "${spec.task}: the ledger could not store a call")
                return receipt(engine, modelId, inferenceMode = null, reasons, latency)
            }

            private fun receipt(answer: Answer<T>): InferenceReceipt =
                receipt(
                    engine = answer.identity.engine,
                    modelId = answer.identity.modelId,
                    inferenceMode = answer.mode.name,
                    reasons = answer.reasons,
                    latencyMs = nowMs() - startedAt,
                )

            private fun receipt(
                engine: AiEngine?,
                modelId: String?,
                inferenceMode: String?,
                reasons: List<ReasonCode>,
                latencyMs: Long,
            ) = InferenceReceipt(
                task = spec.task,
                route = decision.route,
                engine = engine,
                modelId = modelId,
                inferenceMode = inferenceMode,
                reasons = reasons,
                latencyMs = latencyMs,
                estimatedTokens = route.estimatedTokens,
                origin = route.origin,
                sentToCloud = sentToCloud,
            )
        }

        private fun nowMs(): Long = clock.now().toEpochMilli()

        private companion object {
            const val TAG = "HybridInference"
            const val RULES_MODEL_ID = "rules"
            const val MAX_CAUSE_DEPTH = 8

            /** Firebase AI Logic's endpoint, whichever Gemini backend is configured. */
            const val AI_LOGIC_HOST = "firebasevertexai.googleapis.com"
        }
    }
