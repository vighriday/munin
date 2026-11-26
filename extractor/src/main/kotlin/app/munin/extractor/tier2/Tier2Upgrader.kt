package app.munin.extractor.tier2

import app.munin.core.ai.inference.AiTasks
import app.munin.core.ai.inference.CardDraft
import app.munin.core.ai.inference.DeviceStateProvider
import app.munin.core.ai.inference.InferenceOutcome
import app.munin.core.ai.inference.InferenceReceipt
import app.munin.core.ai.inference.InferenceRequest
import app.munin.core.ai.inference.InferenceRunner
import app.munin.core.ai.inference.PublicText
import app.munin.core.ai.inference.ReelSummary
import app.munin.core.common.AppResult
import app.munin.core.common.MuninLogger
import app.munin.core.model.Asserted
import app.munin.core.model.CardKind
import app.munin.core.model.Confidence
import app.munin.core.model.ExtractionKind
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SensitivityCategory
import app.munin.core.model.SensitivityLevel
import app.munin.core.model.SignalState
import app.munin.core.model.WatchSpanId
import app.munin.core.routing.Route
import app.munin.extractor.EXTRACTOR_VERSION
import app.munin.extractor.classify.SensitivityClassifier
import app.munin.extractor.guard.CitationVerifier
import app.munin.extractor.guard.GroundingKind
import app.munin.extractor.internal.CardFieldWriter
import app.munin.extractor.model.TypedExtraction
import app.munin.vault.GraphBuilder
import app.munin.vault.GraphRepository
import app.munin.vault.MemoryRepository
import app.munin.vault.VectorIndex
import app.munin.vault.WatchSpanRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.time.Instant
import javax.inject.Inject

/**
 * The deferred (Tier-2) upgrade of one memory, through hybrid inference. Given a closed span's id it finds
 * the Memory Object the span produced and asks for a `REEL_SUMMARY` and a `CARD_EXTRACT` over the
 * creator's original words. The privacy router decides where each runs (Gemini Nano, Gemma, the cloud, or
 * the deterministic rules), and every stored value carries the engine, model and reasons that made it.
 *
 * - Sensitivity is re-classified over the full evidence before any model reads it, and excluded content
 *   is purged rather than sent anywhere.
 * - A summary must pass the grounding check; card values are scored against the original words.
 * - After an upgrade the memory is re-embedded, its card fields replaced and its graph entries refreshed.
 * - A request that has to wait (for the foreground, or for a charger before Gemma runs in the background)
 *   changes nothing, so the job can run again later.
 *
 * Best-effort and non-throwing: a failure returns an [Outcome], never crashes the caller.
 */
class Tier2Upgrader
    @Inject
    constructor(
        private val watchSpans: WatchSpanRepository,
        private val memories: MemoryRepository,
        private val inference: InferenceRunner,
        private val device: DeviceStateProvider,
        private val sensitivityClassifier: SensitivityClassifier,
        private val cardFieldWriter: CardFieldWriter,
        private val vectorIndex: VectorIndex,
        private val graph: GraphRepository,
        private val logger: MuninLogger,
    ) {
        enum class Outcome {
            UPGRADED,

            /** A model already upgraded this memory, for example on an earlier watch of the same reel. */
            ALREADY_UPGRADED,
            NO_MEMORY,
            NO_TEXT,
            UNGROUNDED,

            /** The router wants the app in the foreground, where an on-device model can run. */
            DEFERRED,

            /** In the background Gemma would run, and Gemma work waits for a charger. */
            WAITING_FOR_CHARGING,
            ERROR,
            EXCLUDED_PURGED,
        }

        private val graphBuilder = GraphBuilder(graph)

        /**
         * [itemId] is the closed span id the job was scheduled with. [charging] is whether the phone is on
         * a charger; it only matters in the background, where Gemma is the only on-device engine.
         */
        suspend fun upgrade(
            itemId: String,
            charging: Boolean = true,
        ): Outcome {
            return try {
                val span = watchSpans.getById(WatchSpanId(itemId))
                val memoryId = span?.memoryId
                if (memoryId == null) {
                    logger.w(TAG, "tier2: no memory linked to span=$itemId yet")
                    return Outcome.NO_MEMORY
                }
                val memory = memories.getById(memoryId) ?: return Outcome.NO_MEMORY
                if (memory.summary?.provenance?.isModelUpgrade() == true) return Outcome.ALREADY_UPGRADED
                val words = originalWords(memory, span.captionText)
                if (words.isBlank()) return Outcome.NO_TEXT

                // Fail-closed before any model reads the words: evidence the realtime pass never saw, such
                // as a transcript, can reveal excluded content. Escalate only, never downgrade.
                val reclassified = sensitivityClassifier.classify(words)
                val escalated = memory.escalateSensitivity(reclassified)
                if (escalated.sensitivity.level == SensitivityLevel.EXCLUDED) return purge(memoryId)

                val summaryRequest = summaryRequest(escalated, words)
                val cardRequest = cardRequest(escalated, words)
                if (waitsForCharging(summaryRequest, charging) || waitsForCharging(cardRequest, charging)) {
                    return Outcome.WAITING_FOR_CHARGING
                }
                val summary =
                    when (val outcome = inference.run(summaryRequest)) {
                        is InferenceOutcome.Refused -> return purge(memoryId)
                        is InferenceOutcome.Deferred -> return Outcome.DEFERRED
                        is InferenceOutcome.Model, is InferenceOutcome.Rules -> outcome
                    }
                val card =
                    when (val outcome = inference.run(cardRequest)) {
                        is InferenceOutcome.Refused -> return purge(memoryId)
                        is InferenceOutcome.Deferred -> return Outcome.DEFERRED
                        is InferenceOutcome.Model -> outcome
                        // The rules' card is the one Tier-1 already stored; nothing to replace it with.
                        is InferenceOutcome.Rules -> null
                    }
                // The answers are in: store all of them, even if the caller is cancelled meanwhile, so a
                // memory is never left half upgraded.
                withContext(NonCancellable) { persist(memoryId, reclassified, words, summary, card) }
            } catch (e: CancellationException) {
                // A cancelled worker is not a failed job; rethrow so the coroutine unwinds.
                throw e
            } catch (e: Exception) {
                logger.e(TAG, "tier2 upgrade threw for item=$itemId", e)
                Outcome.ERROR
            }
        }

        private suspend fun persist(
            memoryId: MemoryId,
            reclassified: SensitivityCategory,
            words: String,
            summary: InferenceOutcome<ReelSummary>,
            card: InferenceOutcome.Model<CardDraft>?,
        ): Outcome {
            val now = Instant.now()
            // Read again: the inference took time, and the memory may have been rewatched or deleted. A
            // deleted memory must not come back.
            val current = memories.getById(memoryId) ?: return Outcome.NO_MEMORY
            val summaryValue = summary.valueOrNull
            val summaryConfidence =
                summaryValue?.summary?.let { CitationVerifier.confidence(it, words, GroundingKind.SUMMARY) }
            if (summaryValue != null && summaryConfidence == null) {
                logger.w(TAG, "tier2: summary not grounded in the evidence; keeping the prior summary")
            }
            val typed =
                card?.let { CardDraftMapper.toTyped(it.value, words, it.receipt.provenance(Modality.CAPTION, now)) }
                    ?: TypedExtraction.Untyped
            var upgraded = current.escalateSensitivity(reclassified)
            if (summaryValue != null && summaryConfidence != null) {
                val provenance = summary.receipt.provenance(Modality.FUSED, now)
                val upgradedSummary =
                    Asserted(summaryValue.summary, Confidence(summaryConfidence), SignalState.OK, provenance)
                upgraded =
                    upgraded.copy(
                        summary = upgradedSummary,
                        topic = upgraded.topic ?: groundedTopic(summaryValue.topics, words, provenance),
                    )
            }
            if (typed != TypedExtraction.Untyped && card != null) {
                upgraded = upgraded.copy(extractionKind = card.value.kind.toExtractionKind())
            }
            val changed = upgraded != current
            if (!changed && typed == TypedExtraction.Untyped) return Outcome.UNGROUNDED
            if (changed) {
                val saved = memories.save(upgraded.copy(updatedAt = now))
                if (saved is AppResult.Failure) {
                    logger.w(TAG, "tier2: could not save memory=${memoryId.value}: ${saved.error}")
                    return Outcome.ERROR
                }
            }
            if (typed != TypedExtraction.Untyped) cardFieldWriter.write(memoryId, typed)
            if (summaryConfidence == null && typed == TypedExtraction.Untyped) return Outcome.UNGROUNDED
            refresh(upgraded, words, typed)
            logger.i(TAG, "tier2: upgraded memory=${memoryId.value}")
            return Outcome.UPGRADED
        }

        /** Re-embeds the memory over its new text and rewrites its graph node and edges. */
        private suspend fun refresh(
            memory: MemoryObject,
            words: String,
            typed: TypedExtraction,
        ) {
            val title =
                when (typed) {
                    is TypedExtraction.Recipe -> typed.title?.value
                    is TypedExtraction.Workout -> typed.title?.value
                    is TypedExtraction.Tutorial -> typed.title?.value
                    is TypedExtraction.Product -> typed.name?.value
                    is TypedExtraction.Place -> typed.name?.value
                    is TypedExtraction.Opinion -> typed.subject?.value
                    TypedExtraction.Untyped -> null
                }
            val text =
                listOfNotNull(memory.creator?.handle, title, memory.summary?.value, memory.topic?.value, words)
                    .distinct()
                    .joinToString(" ")
                    .trim()
            if (text.isNotEmpty()) {
                val indexed = vectorIndex.index(memory.id, text)
                if (indexed is AppResult.Failure) logger.w(TAG, "tier2: re-embedding failed: ${indexed.error}")
            }
            graphBuilder.build(memory)
        }

        private suspend fun purge(memoryId: MemoryId): Outcome {
            memories.delete(memoryId)
            logger.i(TAG, "tier2: excluded content → purged memory=${memoryId.value}")
            return Outcome.EXCLUDED_PURGED
        }

        /** In the background, without a charger, any route Gemma could serve waits; the cloud may still go. */
        private suspend fun waitsForCharging(
            request: InferenceRequest<*>,
            charging: Boolean,
        ): Boolean {
            if (charging) return false
            val state = device.current()
            if (state.foreground || !state.gemma.usable) return false
            return inference.preview(request).route !in ROUTES_WITHOUT_GEMMA
        }

        private fun summaryRequest(
            memory: MemoryObject,
            words: String,
        ) = InferenceRequest(
            definition = AiTasks.reelSummary,
            vars = mapOf("caption" to PublicText(words)),
            storedSensitivity = memory.sensitivity.level,
            memoryId = memory.id.value,
            fallback = { ReelSummary(extractiveSummary(words), emptyList()) },
        )

        private fun cardRequest(
            memory: MemoryObject,
            words: String,
        ) = InferenceRequest(
            definition = AiTasks.cardExtract,
            vars =
                mapOf(
                    "creator" to PublicText(memory.creator?.handle.orEmpty()),
                    "caption" to PublicText(words),
                ),
            storedSensitivity = memory.sensitivity.level,
            memoryId = memory.id.value,
            fallback = { EMPTY_DRAFT },
        )

        /**
         * The creator's own words: caption, on-screen text and transcript. Never an earlier summary, so a
         * value found verbatim is the creator's and keeps their language.
         */
        private fun originalWords(
            memory: MemoryObject,
            captionText: String?,
        ): String =
            listOfNotNull(captionText, memory.onScreenText?.value, memory.transcript?.value)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString("\n")

        private fun groundedTopic(
            topics: List<String>,
            words: String,
            provenance: Provenance,
        ): Asserted<String>? =
            topics.firstNotNullOfOrNull { topic ->
                CitationVerifier.confidence(topic, words, GroundingKind.VALUE)?.let {
                    Asserted(topic, Confidence(it), SignalState.OK, provenance)
                }
            }

        /** Raise sensitivity to [candidate] only if it gates higher; never downgrade. */
        private fun MemoryObject.escalateSensitivity(candidate: SensitivityCategory): MemoryObject =
            if (candidate.level > sensitivity.level) copy(sensitivity = candidate) else this

        private fun CardKind.toExtractionKind(): ExtractionKind =
            ExtractionKind.entries.firstOrNull { it.name == name } ?: ExtractionKind.OTHER

        private companion object {
            const val TAG = "Tier2Upgrader"
            const val SUMMARY_CHAR_BUDGET = 280

            val ROUTES_WITHOUT_GEMMA = setOf(Route.ONLY_IN_CLOUD, Route.RULES, Route.DEFER, Route.REFUSE)

            val EMPTY_DRAFT =
                CardDraft(
                    kind = CardKind.GENERIC,
                    title = "",
                    ingredients = emptyList(),
                    steps = emptyList(),
                    items = emptyList(),
                    places = emptyList(),
                    confidence = 0.0,
                )

            private val SENTENCE_BREAK = Regex("(?<=[.!?।])\\s+|\\n+")

            /** The deterministic summary: the longest sentences, in their order, within a short budget. */
            fun extractiveSummary(words: String): String {
                val sentences = words.split(SENTENCE_BREAK).map { it.trim() }.filter { it.isNotEmpty() }
                if (sentences.isEmpty()) return words.take(SUMMARY_CHAR_BUDGET)
                val chosen = mutableSetOf<String>()
                var used = 0
                for (sentence in sentences.sortedByDescending { it.length }) {
                    if (used + sentence.length > SUMMARY_CHAR_BUDGET && chosen.isNotEmpty()) break
                    chosen += sentence
                    used += sentence.length
                }
                return sentences.filter { it in chosen }.joinToString(" ")
            }
        }
    }

/** A model wrote this, through the router; the rules' and Tier-1's own values don't count. */
private fun Provenance.isModelUpgrade(): Boolean = runnerTier != RunnerTier.ON_DEVICE_LOW && routingReasons.any()

/**
 * The provenance an answer earns: the engine and model the receipt names and the router's reasons. An
 * on-device answer whose engine went unreported keeps no model id, so its chip claims no particular model.
 */
internal fun InferenceReceipt.provenance(
    modality: Modality,
    at: Instant,
): Provenance =
    Provenance(
        modality = modality,
        modelId = modelId.takeIf { engine != null },
        runnerTier = engine?.runnerTier ?: RunnerTier.ON_DEVICE_HIGH,
        evidenceSpan = null,
        extractorVersion = EXTRACTOR_VERSION,
        capturedAt = at,
        routingReasons = reasons.map { it.name },
    )
