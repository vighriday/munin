package app.munin.recorder

import app.munin.core.model.WatchSpan

/**
 * Seam for the **realtime (tier-1) extraction** that runs the instant the Segmenter closes a reel:
 * turn the finalized [WatchSpan] into a persisted **Memory Object** (the product's identity unit —
 * creator / caption / summary / topic, all deterministic, no heavy ML). Declared here in `:recorder`
 * so the capture spine can trigger extraction without depending on `:extractor` (which depends on
 * `:recorder` **and** `:vault`, so it — not the capture spine — is where the two meet). The real
 * implementation lives in `:extractor` and is bound via Hilt; this mirrors [ExtractionScheduler].
 *
 * Contract: implementations MUST be idempotent per span (re-closing/re-ingesting the same span must
 * not mint a second Memory Object) and MUST NOT throw — realtime extraction is best-effort and must
 * never crash or stall the capture consumer. The heavy ML upgrade happens later in the deferred tier
 * ([ExtractionScheduler] → the tier-2 worker).
 */
interface RealtimeExtractionSink {
    /** Extract + persist a Memory Object for the just-closed [span]. Best-effort; never throws. */
    suspend fun onSpanClosed(span: WatchSpan)

    /** A no-op used where realtime extraction should not run (tests, or a disabled build). */
    object NoOp : RealtimeExtractionSink {
        override suspend fun onSpanClosed(span: WatchSpan) = Unit
    }
}
