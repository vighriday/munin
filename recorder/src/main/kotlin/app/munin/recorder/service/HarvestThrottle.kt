package app.munin.recorder.service

import app.munin.recorder.A11yEventType

/**
 * Decides which accessibility events are worth a tree walk. Scrolls and window changes always are.
 * Content changes fire many times a second on a reel player (progress, like counts), so they are
 * harvested at most once per [windowMs]. When one is dropped, a single trailing harvest falls due
 * [windowMs] after the last dropped event, so the screen a burst settles on is always read even if no
 * further event arrives.
 *
 * Times are monotonic milliseconds read when the event is handled, never the event's own timestamp,
 * which is stamped when the event was raised and can arrive late or out of order.
 */
internal class HarvestThrottle(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
) {
    private var lastHarvestMs: Long? = null

    /** When the trailing harvest falls due, or null when nothing was dropped since the last harvest. */
    var trailingDueMs: Long? = null
        private set

    /** True when the event at [nowMs] should be harvested now; otherwise a trailing harvest falls due. */
    fun admit(
        type: A11yEventType,
        nowMs: Long,
    ): Boolean {
        val last = lastHarvestMs
        if (type != A11yEventType.WINDOW_CONTENT || last == null || nowMs - last >= windowMs) {
            harvested(nowMs)
            return true
        }
        trailingDueMs = nowMs + windowMs
        return false
    }

    /** The scheduled trailing harvest fired at [nowMs]: true when it is still due and should walk the tree. */
    fun trailingFired(nowMs: Long): Boolean {
        val due = trailingDueMs ?: return false
        if (nowMs < due) return false
        harvested(nowMs)
        return true
    }

    private fun harvested(nowMs: Long) {
        lastHarvestMs = nowMs
        trailingDueMs = null
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 300L
    }
}
