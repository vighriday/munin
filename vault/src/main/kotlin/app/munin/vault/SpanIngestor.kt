package app.munin.vault

import app.munin.core.common.AppResult
import app.munin.core.common.asSuccess
import app.munin.core.model.Uuid
import app.munin.core.model.WatchSpan
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The Recorder→Vault handoff: persist a finalized [WatchSpan] synchronously
 * and enqueue its deferred enrichment on the ingestion queue in one call. Idempotent on the
 * span id — re-ingesting the same span neither duplicates the row (upsert) nor the job (the
 * queue dedupes on the span-derived idempotency key). This is the single seam the Recorder
 * uses after the Segmenter closes a reel; it does not run any ML itself.
 */
@Singleton
class SpanIngestor
    @Inject
    constructor(
        private val watchSpans: WatchSpanRepository,
        private val queue: IngestionQueue,
        private val sessions: SessionRepository,
    ) {
        suspend fun ingest(span: WatchSpan): AppResult<Unit> {
            val saved = watchSpans.save(span)
            if (saved is AppResult.Failure) return saved
            queue.enqueue(
                IngestionJob(
                    id = Uuid.v7(),
                    // Idempotency keyed on the span → re-ingest is a no-op enqueue.
                    idempotencyKey = "enrich:${span.id.value}",
                    watchSpanId = span.id.value,
                ),
            )
            // Bump the owning session's reel tally for the God View grouping (best-effort).
            sessions.incrementReelCount(span.sessionId)
            return Unit.asSuccess()
        }

        /**
         * Records that a reel was watched and nothing about what it was: no creator, caption, content
         * hash or frames, and no enrichment job. This is how a reel classified EXCLUDED is stored, so
         * the content never reaches the database.
         */
        suspend fun ingestWithoutContent(span: WatchSpan): AppResult<Unit> {
            val saved =
                watchSpans.save(
                    span.copy(
                        contentHash = null,
                        creatorHandle = null,
                        captionText = null,
                        frames = emptyList(),
                    ),
                )
            if (saved is AppResult.Failure) return saved
            sessions.incrementReelCount(span.sessionId)
            return Unit.asSuccess()
        }
    }
