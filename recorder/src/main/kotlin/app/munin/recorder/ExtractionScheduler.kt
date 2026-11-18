package app.munin.recorder

/**
 * Seam for handing a freshly-persisted capture item off to the deferred extraction/enrichment tier.
 * Declared here (in `:recorder`) so the capture spine can schedule work without depending on
 * `:extractor` (which depends on `:recorder`); the WorkManager-backed implementation lives in
 * `:extractor` and is bound via Hilt.
 *
 * Implementations MUST be idempotent per [itemId] (enqueue-unique) so re-ingesting the same span
 * doesn't double-schedule, and MUST NOT throw — scheduling is best-effort and never blocks capture.
 */
interface ExtractionScheduler {
    /** Schedule deferred extraction for the item [itemId] (a WatchSpan / capture-event id). */
    fun schedule(itemId: String)

    /** A no-op used where extraction should not run (tests, or an explicitly disabled build). */
    object NoOp : ExtractionScheduler {
        override fun schedule(itemId: String) = Unit
    }
}
