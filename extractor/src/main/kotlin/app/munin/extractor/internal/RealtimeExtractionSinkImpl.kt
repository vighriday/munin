package app.munin.extractor.internal

import app.munin.core.common.AppResult
import app.munin.core.common.MuninLogger
import app.munin.core.model.CaptureEvent
import app.munin.core.model.CaptureEventId
import app.munin.core.model.MemoryId
import app.munin.core.model.SensitivityLevel
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.extractor.Extractor
import app.munin.recorder.RealtimeExtractionSink
import app.munin.vault.GraphBuilder
import app.munin.vault.GraphRepository
import app.munin.vault.MemoryRepository
import app.munin.vault.VectorIndex
import app.munin.vault.WatchSpanRepository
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
        private val logger: MuninLogger,
    ) : RealtimeExtractionSink {
        private val graphBuilder = GraphBuilder(graph)

        override suspend fun onSpanClosed(span: WatchSpan) {
            try {
                // Content-fingerprint dedup: a rewatch of the SAME content must collapse onto the existing
                // canonical Memory Object (bump its watch count) instead of minting a duplicate.
                // The span's contentHash IS the fingerprint; when present, check for an existing
                // canonical row first.
                val fingerprint = span.contentHash
                if (!fingerprint.isNullOrBlank()) {
                    val existing = memories.findByContentFingerprint(fingerprint)
                    if (existing != null) {
                        memories.incrementWatchCount(existing.id)
                        watchSpans.linkToMemory(span.id, existing.id.value)
                        logger.i(TAG, "rewatch of memory=${existing.id.value} — bumped watch count, no duplicate")
                        return
                    }
                }

                val event = span.toCaptureEvent()
                when (val result = extractor.extract(event)) {
                    is AppResult.Failure -> {
                        logger.w(TAG, "realtime extract failed for span=${span.id.value}: ${result.error}")
                        return
                    }
                    is AppResult.Success -> {
                        // FAIL-CLOSED (Sensitivity.kt EXCLUDED contract): content classified
                        // EXCLUDED (e.g. a detected minor) must NOT be persisted at all — not stored then
                        // read-suppressed. Drop the whole memory: no row, no vector, no graph, no card. The
                        // WatchSpan already recorded that *a* reel was watched; only the content is withheld
                        // (symmetric with the extraction-failure path).
                        if (result.data.memory.sensitivity.level == SensitivityLevel.EXCLUDED) {
                            logger.i(TAG, "EXCLUDED content dropped (not persisted) for span=${span.id.value}")
                            return
                        }
                        // Key the Memory Object by content fingerprint when available so
                        // it is the stable canonical id across rewatches; fall back to the span id
                        // only when the surface exposed no content hash. Either way this is
                        // idempotent — re-running the same span upserts the same row.
                        val memory =
                            result.data.memory.copy(
                                id = canonicalId(span),
                                contentFingerprint = fingerprint,
                            )
                        // Atomic: persist the memory (+FTS) AND the span→memory link in one
                        // transaction so a partial failure can't orphan either side.
                        val saved = memories.saveWithSpanLink(memory, span.id.value)
                        if (saved is AppResult.Failure) {
                            logger.w(TAG, "memory save+link failed for span=${span.id.value}: ${saved.error}")
                            return
                        }

                        // Index the memory's text so it's semantically searchable (Recall). The
                        // embedder degrades to the deterministic fallback until EmbeddingGemma is
                        // provisioned on-device, so this never blocks. The heavy embed belongs in the
                        // Tier-2 night batch; wiring it here exercises the full
                        // vector path end-to-end now and moves to the deferred worker once the real
                        // model lands.
                        indexableText(memory, span)?.let { text ->
                            vectorIndex.index(memory.id, text)
                        }

                        // Write the Memory Graph edges for this memory (creator/topic/session/content).
                        // This is what populates the graph the Recall graph leg walks; before this
                        // the graph was schema-only with zero edges ever written.
                        graphBuilder.build(memory)

                        // Persist the typed-extraction fields as a Card. Before this the extractor
                        // produced TypedExtraction and discarded it; now each asserted field is stored
                        // for the Knowledge surfaces. Best-effort — a Card-write failure must never fail
                        // the memory persist, so it's caught by the outer try.
                        cardFieldWriter.write(memory.id, result.data.typed)

                        logger.i(TAG, "persisted memory=${memory.id.value} from span=${span.id.value}")
                    }
                }
            } catch (e: Exception) {
                // Never propagate — the capture consumer must keep draining regardless.
                logger.e(TAG, "realtime extraction threw for span=${span.id.value}", e)
            }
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
