package app.munin.core.ai.ondevice

import app.munin.core.routing.DetectedLanguage
import app.munin.core.routing.LanguageDetector
import app.munin.core.routing.TokenEstimator
import com.google.firebase.ai.ondevice.interop.CountTokensResponse
import com.google.firebase.ai.ondevice.interop.DownloadStatusInterop
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceNotAvailableException
import com.google.firebase.ai.ondevice.interop.GenerateContentRequest
import com.google.firebase.ai.ondevice.interop.GenerateContentResponse
import com.google.firebase.ai.ondevice.interop.GenerateObjectResponse
import com.google.firebase.ai.ondevice.interop.GenerativeModel
import com.google.firebase.ai.ondevice.interop.ImagePart
import com.google.firebase.ai.ondevice.interop.OnDeviceModelStatusInterop
import com.google.firebase.ai.ondevice.interop.TextPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlin.reflect.KClass

/**
 * The model Firebase AI Logic sees in its on-device slot. Each request goes to the best engine that can
 * serve it now, and moves to the next one if that engine fails, so one SDK call runs Gemini Nano where
 * AICore exists and Gemma everywhere else.
 *
 * The SDK's `PREFER_ON_DEVICE` mode falls back to the cloud when this model throws. That is safe because
 * the privacy router only ever gives that mode data the cloud is allowed to see.
 */
internal class MuninOnDeviceModel(
    private val engines: List<SlotEngine>,
    private val foreground: () -> Boolean,
) : GenerativeModel {
    override suspend fun isAvailable(): Boolean = engineOrder(request = null, language = null).isNotEmpty()

    /** Munin requests neither, and not every engine could honour them. */
    override suspend fun isThinkingModeAvailable(): Boolean = false

    override suspend fun isFunctionCallingAvailable(): Boolean = false

    override suspend fun generateContent(request: GenerateContentRequest): GenerateContentResponse =
        serve(request) { engine ->
            val response = engine.generateContent(request)
            GenerateContentResponse(response.candidates, engine.modelId(), response.thoughtProcess)
        }

    override suspend fun <T : Any> generateObject(
        request: GenerateContentRequest,
        schemaClass: KClass<T>,
    ): GenerateObjectResponse<T> = serve(request) { engine -> engine.generateObject(request, schemaClass) }

    /**
     * Once an engine has streamed part of an answer there is no failover: two engines' text must never be
     * joined into one answer, so the stream fails instead.
     */
    override fun generateContentStream(request: GenerateContentRequest): Flow<GenerateContentResponse> =
        flow {
            val routing = currentCoroutineContext()[RoutingContext]
            val order = engineOrder(request, routing?.language)
            if (order.isEmpty()) throw noEngine(cause = null)
            var failure: Throwable? = null
            var nanoRefused = false
            for (engine in order) {
                if (nanoRefused && engine.kind.isNano) continue
                val end = streamWithBackoff(engine, request, routing)
                if (end == null) {
                    routing?.record(EngineAttempt(engine.kind, AttemptOutcome.SERVED, engine.modelId()))
                    return@flow
                }
                val outcome = note(engine, end.error, routing)
                if (end.emitted) throw end.error
                nanoRefused = nanoRefused || refusesEveryNano(engine, outcome)
                failure = end.error
            }
            throw noEngine(failure)
        }

    override suspend fun countTokens(request: GenerateContentRequest): CountTokensResponse =
        engineOrder(request, currentCoroutineContext()[RoutingContext]?.language)
            .firstOrNull()
            ?.countTokens(request)
            ?: CountTokensResponse(TokenEstimator.estimate(request.text()))

    override suspend fun getBaseModelName(): String = firstEngine().modelId()

    override suspend fun getTokenLimit(): Int = firstEngine().getTokenLimit()

    override suspend fun warmup() = firstEngine().warmup()

    /** Ready if any engine is; otherwise the most hopeful state among them. */
    override suspend fun checkStatus(): OnDeviceModelStatusInterop {
        val statuses = engines.map { it.statusOrUnavailable() }
        return STATUS_PREFERENCE.firstOrNull { it in statuses } ?: OnDeviceModelStatusInterop.UNAVAILABLE
    }

    override fun download(): Flow<DownloadStatusInterop> =
        flow {
            val engine =
                engines.firstOrNull { it.statusOrUnavailable() == OnDeviceModelStatusInterop.DOWNLOADABLE }
                    ?: throw FirebaseAIOnDeviceNotAvailableException("No on-device model can be downloaded")
            emitAll(engine.download())
        }

    private suspend fun <R> serve(
        request: GenerateContentRequest,
        call: suspend (SlotEngine) -> R,
    ): R {
        val routing = currentCoroutineContext()[RoutingContext]
        val order = engineOrder(request, routing?.language)
        if (order.isEmpty()) throw noEngine(cause = null)
        var failure: Throwable? = null
        var nanoRefused = false
        for (engine in order) {
            if (nanoRefused && engine.kind.isNano) continue
            try {
                val result = withBusyBackoff(engine, routing) { call(engine) }
                routing?.record(EngineAttempt(engine.kind, AttemptOutcome.SERVED, engine.modelId()))
                return result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                nanoRefused = nanoRefused || refusesEveryNano(engine, note(engine, e, routing))
                failure = e
            }
        }
        throw noEngine(failure)
    }

    /**
     * AICore applies its rate limit, daily quota and background block to the app rather than to one
     * model, so another Nano configuration would only be refused the same way, after another round of
     * backoff. The request moves straight to Gemma.
     */
    private fun refusesEveryNano(
        engine: SlotEngine,
        outcome: AttemptOutcome,
    ): Boolean = engine.kind.isNano && outcome in APP_WIDE_REFUSALS

    private suspend fun <R> withBusyBackoff(
        engine: SlotEngine,
        routing: RoutingContext?,
        call: suspend () -> R,
    ): R {
        for (pause in BUSY_BACKOFF_MS) {
            try {
                return call()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (engine.classify(e) != AttemptOutcome.BUSY) throw e
                routing?.record(EngineAttempt(engine.kind, AttemptOutcome.BUSY, detail = e.typeName()))
                delay(pause)
            }
        }
        return call()
    }

    /** Streams from [engine], retrying while it is busy. Null means the stream finished cleanly. */
    private suspend fun FlowCollector<GenerateContentResponse>.streamWithBackoff(
        engine: SlotEngine,
        request: GenerateContentRequest,
        routing: RoutingContext?,
    ): StreamFailure? {
        val modelId = engine.modelId()
        for (pause in BUSY_BACKOFF_MS) {
            val end = streamOnce(engine, request, modelId) ?: return null
            if (end.emitted || engine.classify(end.error) != AttemptOutcome.BUSY) return end
            routing?.record(EngineAttempt(engine.kind, AttemptOutcome.BUSY, detail = end.error.typeName()))
            delay(pause)
        }
        return streamOnce(engine, request, modelId)
    }

    private suspend fun FlowCollector<GenerateContentResponse>.streamOnce(
        engine: SlotEngine,
        request: GenerateContentRequest,
        modelId: String,
    ): StreamFailure? {
        var emitted = false
        var error: Throwable? = null
        // `catch` sees only the engine's failures, so an exception from the collector stays the collector's.
        engine
            .generateContentStream(request)
            .catch { error = it }
            .collect { chunk ->
                emitted = true
                emit(GenerateContentResponse(chunk.candidates, modelId, chunk.thoughtProcess))
            }
        val failure = error ?: return null
        if (failure is CancellationException) throw failure
        return StreamFailure(failure, emitted)
    }

    private class StreamFailure(
        val error: Throwable,
        val emitted: Boolean,
    )

    private fun note(
        engine: SlotEngine,
        failure: Throwable,
        routing: RoutingContext?,
    ): AttemptOutcome {
        val outcome = engine.classify(failure)
        if (outcome == AttemptOutcome.QUOTA_EXHAUSTED) engine.onQuotaExhausted()
        routing?.record(EngineAttempt(engine.kind, outcome, detail = failure.typeName()))
        return outcome
    }

    private suspend fun firstEngine(): SlotEngine =
        engineOrder(request = null, language = null).firstOrNull() ?: throw noEngine(cause = null)

    private suspend fun engineOrder(
        request: GenerateContentRequest?,
        language: DetectedLanguage?,
    ): List<SlotEngine> {
        // Nano can't run in the background, so AICore isn't asked about its configurations there.
        val inForeground = foreground()
        val candidates =
            engines
                .filter { inForeground || !it.kind.isNano }
                .map { EngineCandidate(it.kind, it.availability(), it.maxImages) }
        val order =
            EngineSelector.order(
                candidates = candidates,
                foreground = inForeground,
                // The router knows the language of the data; without it, read the request's own text.
                language = language ?: request?.let { LanguageDetector.detect(it.text()) },
                imageCount = request?.parts?.count { it is ImagePart } ?: 0,
            )
        return order.map { kind -> engines.first { it.kind == kind } }
    }

    private suspend fun SlotEngine.statusOrUnavailable(): OnDeviceModelStatusInterop =
        try {
            checkStatus()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            OnDeviceModelStatusInterop.UNAVAILABLE
        }

    private fun noEngine(cause: Throwable?) =
        FirebaseAIOnDeviceNotAvailableException("No on-device engine could serve this request", cause)

    private fun GenerateContentRequest.text(): String =
        parts.filterIsInstance<TextPart>().joinToString(separator = " ") { it.text }

    private fun Throwable.typeName(): String = this::class.java.simpleName

    internal companion object {
        /** Pauses between attempts while AICore reports it is busy. */
        val BUSY_BACKOFF_MS = longArrayOf(200, 800, 2_000)

        private val APP_WIDE_REFUSALS =
            setOf(AttemptOutcome.BUSY, AttemptOutcome.QUOTA_EXHAUSTED, AttemptOutcome.BLOCKED_IN_BACKGROUND)

        private val STATUS_PREFERENCE =
            listOf(
                OnDeviceModelStatusInterop.AVAILABLE,
                OnDeviceModelStatusInterop.DOWNLOADING,
                OnDeviceModelStatusInterop.DOWNLOADABLE,
            )
    }
}
