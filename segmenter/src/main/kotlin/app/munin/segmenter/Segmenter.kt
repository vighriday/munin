package app.munin.segmenter

import app.munin.core.model.RawEvent
import app.munin.core.model.SessionId
import app.munin.core.model.WatchSpan
import java.time.Instant

/**
 * The Segmenter's public seam. Drives one [ReelStateMachine] per
 * session and surfaces finalized [WatchSpan]s. The Recorder feeds it the normalized event
 * stream; the implementation reports every span + state change to the observability bus so
 * the God View shows segmentation happening live, then hands the span onward.
 */
interface Segmenter {
    /**
     * Feed one capture event for a session. Returns the finalized [WatchSpan] if this event
     * closed a reel, else null. Idempotent per event — safe to call from a single consumer.
     */
    fun onEvent(
        sessionId: SessionId,
        event: RawEvent,
    ): WatchSpan?

    /** Force-close the session's open reel (screen off / capture stop) and return it if any. */
    fun endSession(
        sessionId: SessionId,
        at: Instant,
    ): WatchSpan?
}

/** Where finalized spans go next (the Vault, in wiring). Kept narrow + swappable. */
fun interface WatchSpanSink {
    suspend fun onSpan(span: WatchSpan)
}
