package app.munin.extractor.internal

import app.munin.core.common.AppResult
import app.munin.core.common.MuninLogger
import app.munin.core.crypto.isVaultUnavailable
import app.munin.core.model.CaptureEvent
import app.munin.core.model.CaptureEventId
import app.munin.core.model.MemoryId
import app.munin.core.model.SensitivityLevel
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.extractor.Extractor
import app.munin.extractor.classify.SensitivityClassifier
import app.munin.recorder.ExtractionOutcome
import app.munin.recorder.RealtimeExtractionSink
import app.munin.vault.GraphBuilder
import app.munin.vault.GraphRepository
import app.munin.vault.MemoryRepository
import app.munin.vault.VectorIndex
import app.munin.vault.WatchSpanRepository
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Realtime (tier-1) extraction wired to the capture spine: on span close, bridge the [WatchSpan] to
 * a [CaptureEvent], run the deterministic [Extractor] (no heavy ML), persist the resulting
 * **Memory Object**, and link the span to it. This is the seam that makes the product's identity
 * object actually EXIST at runtime — before this, only WatchSpans were stored and no Memory Object
 * was ever persisted.
 *
 * Lives in `:extractor` because that module is where `:vault` (the Memory Object sink) and
 * `:recorder` (the [RealtimeExtractionSink] seam) meet without a dependency cycle. Bound via Hilt to
 * the `NoOp` seam the capture spine depends on.
 *
 * **Idempotent + non-throwing (contract).** The [MemoryId] and [CaptureEventId] are DERIVED from the
 * span id, so re-closing/re-ingesting the same span re-runs extraction to the SAME Memory Object id
 * (the repository upsert overwrites rather than duplicating). Every failure is caught and logged —
 * realtime extraction is best-effort and must never crash or stall the single capture consumer.
 */
@Singleton
class RealtimeExtractionSinkImpl
    @Inject
    constructor(
        private val extractor: Extractor,
        private val memories: MemoryRepository,
        private val watchSpans: WatchSpanRepository,
        private val vectorIndex: VectorIndex,
        private val graph: GraphRepository,
        private val cardFieldWriter: CardFieldWriter,
        private val sensitivityClassifier: SensitivityClassifier,
        private val logger: MuninLogger,
    ) : RealtimeExtractionSink {
        private val graphBuilder = GraphBuilder(graph)

        override fun isExcluded(span: WatchSpan): Boolean {
            val caption = span.captionText?.takeIf { it.isNotBlank() } ?: return false
            return sensitivityClassifier.classify(caption).level == SensitivityLevel.EXCLUDED
        }

        override suspend fun onSpanClosed(span: WatchSpan): ExtractionOutcome =
            try {
                collapseRewatch(span) ?: extractAndSave(span)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Never propagate — the capture consumer must keep draining regardless.
                logger.e(TAG, "realtime extraction threw for span=${span.id.value}", e)
                failureOutcome(e)
            }

        /**
         * Content-fingerprint dedup: a rewatch of the SAME content must collapse onto the existing
         * canonical Memory Object (bump its watch count) instead of minting a duplicate. The span's
         * contentHash IS the fingerprint. Returns null when this span is not a rewatch.
         */
        private suspend fun collapseRewatch(span: WatchSpan): ExtractionOutcome? {
            val fingerprint = span.contentHash
            if (fingerprint.isNullOrBlank()) return null
            val existing = memories.findByContentFingerprint(fingerprint) ?: return null
            val bumped = memories.incrementWatchCount(existing.id)
            if (bumped is AppResult.Failure) return failureOutcome(bumped.error.cause)
            val linked = watchSpans.linkToMemory(span.id, existing.id.value)
            if (linked is AppResult.Failure) return failureOutcome(linked.error.cause)
            logger.i(TAG, "rewatch of memory=${existing.id.value} — bumped watch count, no duplicate")
            return ExtractionOutcome.SAVED
        }

        private suspend fun extractAndSave(span: WatchSpan): ExtractionOutcome =
            when (val result = extractor.extract(span.toCaptureEvent())) {
                is AppResult.Failure -> {
                    logger.w(TAG, "realtime extract failed for span=${span.id.value}: ${result.error}")
                    if (result.error.cause?.isVaultUnavailable() == true) {
                        ExtractionOutcome.VAULT_UNAVAILABLE
                    } else {
                        ExtractionOutcome.NOT_EXTRACTED
                    }
                }
                is AppResult.Success -> {
                    // FAIL-CLOSED (Sensitivity.kt EXCLUDED contract): excluded content must NOT be
                    // persisted at all. The pipeline asks isExcluded before it saves anything, so this
                    // is the second line of defense: no row, no vector, no graph, no card.
                    if (result.data.memory.sensitivity.level == SensitivityLevel.EXCLUDED) {
                        logger.i(TAG, "EXCLUDED content dropped (not persisted) for span=${span.id.value}")
                        ExtractionOutcome.NOT_EXTRACTED
                    } else {
                        // Key the Memory Object by content fingerprint when available so it is the
                        // stable canonical id across rewatches; fall back to the span id only when the
                        // surface exposed no content hash. Either way this is idempotent — re-running
                        // the same span upserts the same row.
                        val memory =
                            result.data.memory.copy(
                                id = canonicalId(span),
                                contentFingerprint = span.contentHash,
                            )
                        // Atomic: persist the memory (+FTS) AND the span→memory link in one
                        // transaction so a partial failure can't orphan either side.
                        val saved = memories.saveWithSpanLink(memory, span.id.value)
                        if (saved is AppResult.Failure) {
                            logger.w(TAG, "memory save+link failed for span=${span.id.value}: ${saved.error}")
                            failureOutcome(saved.error.cause)
                        } else {
                            enrich(memory, span) { cardFieldWriter.write(memory.id, result.data.typed) }
                            logger.i(TAG, "persisted memory=${memory.id.value} from span=${span.id.value}")
                            ExtractionOutcome.SAVED
                        }
                    }
                }
            }

        /**
         * Everything derived from a memory that is already saved: its vector, its graph edges and its
         * typed card. Best effort, because a failure here must not report the saved memory as lost.
         */
        private suspend fun enrich(
            memory: app.munin.core.model.MemoryObject,
            span: WatchSpan,
            writeCard: suspend () -> Unit,
        ) {
            try {
                // Index the memory's text so it's semantically searchable (Recall). The embedder
                // degrades to the deterministic fallback until EmbeddingGemma is provisioned on-device,
                // so this never blocks.
                indexableText(memory, span)?.let { text ->
                    vectorIndex.index(memory.id, text)
                }
                // The Memory Graph edges (creator/topic/session/content) the Recall graph leg walks.
                graphBuilder.build(memory)
                // The typed-extraction fields, stored as a Card for the Knowledge surfaces.
                writeCard()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.e(TAG, "memory saved, but enrichment failed for span=${span.id.value}", e)
            }
        }

        private fun failureOutcome(cause: Throwable?): ExtractionOutcome =
            if (cause?.isVaultUnavailable() == true) {
                ExtractionOutcome.VAULT_UNAVAILABLE
            } else {
                ExtractionOutcome.STORAGE_FAILED
            }

        /** The text an embedding is computed over: creator + caption + any extracted summary/topic.
         *  Null when there's nothing meaningful to embed (don't index empty vectors). */
        private fun indexableText(
            memory: app.munin.core.model.MemoryObject,
            span: WatchSpan,
        ): String? =
            listOfNotNull(
                memory.creator?.handle,
                span.captionText,
                memory.summary?.value,
                memory.topic?.value,
            ).joinToString(" ").trim().ifBlank { null }

        /** Bridge the lightweight span into the Extractor's input unit. onScreenText stays null —
         *  a11y capture carries no OCR; that arrives in the deferred ML tier. */
        private fun WatchSpan.toCaptureEvent(): CaptureEvent =
            CaptureEvent(
                id = CaptureEventId("evt-${id.value}"),
                sourceApp = sourceApp,
                occurredAt = enterAt,
                sessionId = sessionId,
                onScreenText = null,
                captionText = captionText,
                creatorHandle = creatorHandle,
                mediaBlobId = null,
            )

        /**
         * The canonical Memory Object id for a span. Prefer a content-fingerprint-derived id so
         * every watch of the same reel maps to ONE object; fall back to a span-derived
         * id when the surface exposed no content hash. Both keep the sink idempotent.
         */
        private fun canonicalId(span: WatchSpan): MemoryId {
            val fp = span.contentHash
            return if (!fp.isNullOrBlank()) MemoryId("mem-fp-$fp") else memoryIdFor(span.id)
        }

        private companion object {
            const val TAG = "RealtimeExtraction"

            fun memoryIdFor(spanId: WatchSpanId): MemoryId = MemoryId("mem-${spanId.value}")
        }
    }
