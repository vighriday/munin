package app.munin.extractor.tier2

import app.munin.core.common.MuninLogger
import app.munin.core.ml.LlmService
import app.munin.core.model.Asserted
import app.munin.core.model.Confidence
import app.munin.core.model.MemoryObject
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SensitivityLevel
import app.munin.core.model.SignalState
import app.munin.core.model.WatchSpanId
import app.munin.extractor.EXTRACTOR_VERSION
import app.munin.extractor.classify.SensitivityClassifier
import app.munin.extractor.guard.CitationVerifier
import app.munin.vault.MemoryRepository
import app.munin.vault.WatchSpanRepository
import kotlinx.coroutines.CancellationException
import java.time.Instant
import javax.inject.Inject

/**
 * The deferred (Tier-2) upgrade stage. Given a closed span's id, it finds the
 * Memory Object that span produced and upgrades its summary through the LLM ladder ([LlmService]) —
 * a real stage, not the former no-op. Today the ladder's deterministic rung runs (extractive, honest);
 * when Gemma 4 on LiteRT-LM is provisioned the SAME call flows through the generative engine
 * (DEVICE-PROOF-PENDING for that path).
 *
 * Pure orchestration over injected collaborators → unit-testable with fakes, no Android, no model.
 * Best-effort + non-throwing: a failure returns an [Outcome], never crashes the worker.
 */
class Tier2Upgrader
    @Inject
    constructor(
        private val watchSpans: WatchSpanRepository,
        private val memories: MemoryRepository,
        private val llm: LlmService,
        private val sensitivityClassifier: SensitivityClassifier,
        private val logger: MuninLogger,
    ) {
        enum class Outcome { UPGRADED, NO_MEMORY, NO_TEXT, UNGROUNDED, LLM_UNAVAILABLE, ERROR, EXCLUDED_PURGED }

        /** [itemId] is the closed span id the tier-2 job was scheduled with. */
        suspend fun upgrade(itemId: String): Outcome {
            return try {
                val span = watchSpans.getById(WatchSpanId(itemId))
                val memoryId = span?.memoryId
                if (memoryId == null) {
                    logger.w(TAG, "tier2: no memory linked to span=$itemId yet")
                    return Outcome.NO_MEMORY
                }
                val memory = memories.getById(memoryId) ?: return Outcome.NO_MEMORY

                if (!llm.isAvailable) return Outcome.LLM_UNAVAILABLE
                val evidence = evidenceFor(memory, span.captionText)
                if (evidence.isBlank()) return Outcome.NO_TEXT

                val result = llm.generate(SUMMARY_PROMPT + evidence)
                if (result.text.isBlank()) return Outcome.NO_TEXT

                // Anti-hallucination gate: the summary is persisted as an asserted fact
                // with SignalState.OK — so it MUST be grounded in the evidence before it's saved. Today's
                // extractive rung is grounded by construction, but the SAME generate() call flows through
                // generative Gemma once provisioned, at which point an ungrounded/hallucinated summary
                // would otherwise be stored as fact and surfaced in Recall. If not grounded, drop the
                // upgrade and keep the prior summary rather than assert something the evidence can't back.
                if (!CitationVerifier.isSummaryGrounded(result.text, evidence)) {
                    logger.w(TAG, "tier2: generated summary not grounded in evidence → keeping prior summary")
                    return Outcome.UNGROUNDED
                }

                // Re-classify sensitivity over the FULL tier-2 evidence. Realtime
                // classified only caption + OCR; a transcript surfaced here may introduce sensitive
                // content. Only ever ESCALATE (max of prior + new) — never downgrade a category that
                // realtime already set. This keeps the gates honest for spoken-only sensitive content.
                val reclassified = sensitivityClassifier.classify(evidence)
                // Fail-closed (Sensitivity.kt EXCLUDED contract): if tier-2 evidence (e.g. a
                // transcript) reveals EXCLUDED content the realtime pass missed, PURGE the memory rather
                // than store it. escalateSensitivity only raises, so evaluate the escalated level.
                if (memory.escalateSensitivity(reclassified).sensitivity.level == SensitivityLevel.EXCLUDED) {
                    memories.delete(memoryId)
                    logger.i(TAG, "tier2: reclassified EXCLUDED → purged memory=${memoryId.value}")
                    return Outcome.EXCLUDED_PURGED
                }
                val upgraded =
                    memory
                        .withUpgradedSummary(result.text, result.confidence, result.runnerTier, result.modelId)
                        .escalateSensitivity(reclassified)
                memories.save(upgraded)
                logger.i(TAG, "tier2: upgraded summary for memory=${memoryId.value}")
                Outcome.UPGRADED
            } catch (e: CancellationException) {
                // Structured cancellation: a cancelled worker is NOT a failed job.
                // Rethrow so the coroutine unwinds correctly instead of being mislabeled Outcome.ERROR.
                throw e
            } catch (e: Exception) {
                logger.e(TAG, "tier2 upgrade threw for item=$itemId", e)
                Outcome.ERROR
            }
        }

        /** The text the LLM summarizes: existing summary + on-screen text + caption (deduped, joined). */
        private fun evidenceFor(
            memory: MemoryObject,
            captionText: String?,
        ): String =
            listOfNotNull(
                memory.summary?.value,
                memory.onScreenText?.value,
                memory.transcript?.value,
                captionText,
            ).distinct().joinToString(". ").trim()

        /** Raise this memory's sensitivity to [candidate] iff [candidate] gates at a higher level;
         *  never downgrade what realtime already established. */
        private fun MemoryObject.escalateSensitivity(
            candidate: app.munin.core.model.SensitivityCategory,
        ): MemoryObject = if (candidate.level > sensitivity.level) copy(sensitivity = candidate) else this

        private fun MemoryObject.withUpgradedSummary(
            text: String,
            confidence: Float,
            runnerTier: RunnerTier,
            modelId: String,
        ): MemoryObject {
            val now = Instant.now()
            return copy(
                summary =
                    Asserted(
                        value = text,
                        confidence = Confidence(confidence),
                        signalState = SignalState.OK,
                        provenance =
                            Provenance(
                                modality = Modality.FUSED,
                                // Honest provenance: the model id + tier the ladder ACTUALLY
                                // used — the deterministic rung reports its own id + ON_DEVICE_LOW; real
                                // Gemma reports ON_DEVICE_HIGH. No longer hardcoded to a high-tier claim.
                                modelId = modelId,
                                runnerTier = runnerTier,
                                evidenceSpan = null,
                                extractorVersion = EXTRACTOR_VERSION,
                                capturedAt = now,
                            ),
                    ),
                updatedAt = now,
            )
        }

        private companion object {
            const val TAG = "Tier2Upgrader"
            const val SUMMARY_PROMPT =
                "Summarize the watched content using ONLY the evidence below. Do not invent facts.\nEVIDENCE:\n"
        }
    }
