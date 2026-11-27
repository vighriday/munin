package app.munin.segmenter

/**
 * The watch time of one open reel: the sum of the intervals in which the player was on screen with its
 * clock running, not the wall time between the reel opening and closing.
 *
 * - Time away is never counted. [lost] pauses the clock at the last moment the reel was confirmed on
 *   screen, and the next [seen] resumes it from that reading, not from when the player left.
 * - A pause on screen stops the clock too. When the player shows its position, the clock stops once
 *   that position has not moved for [progressStallMs]. When it shows none, there is no other way to
 *   tell a pause from watching, so the clock stops after [idleStopMs] with no event at all.
 *
 * Times are epoch milliseconds passed in by the caller, so the clock is pure and replayable.
 */
internal class WatchClock(
    startMs: Long,
    progressSeconds: Int?,
    private val idleStopMs: Long,
    private val progressStallMs: Long,
) {
    private var creditedMs = 0L
    private var runStartMs: Long? = startMs
    private var runEndMs = startMs
    private var lastEventMs = startMs
    private var progress: Int? = progressSeconds
    private var progressMovedMs = startMs
    private var progressShown = progressSeconds != null

    /** The last moment the reel was confirmed on screen: where a closed reel's exit lands. */
    var lastSeenMs: Long = startMs
        private set

    /** False from [lost] until the next [seen]. */
    var present: Boolean = true
        private set

    /** Watch time so far. */
    val dwellMs: Long get() = creditedMs + (runStartMs?.let { runEndMs - it } ?: 0L)

    /** True when the reel has been off screen for longer than [windowMs] at [atMs]. */
    fun awayLongerThan(
        atMs: Long,
        windowMs: Long,
    ): Boolean = !present && atMs - lastSeenMs > windowMs

    /** A clean reading of the player on this reel, with the player's position when it shows one. */
    fun seen(
        atMs: Long,
        progressSeconds: Int?,
    ) {
        if (present) {
            extendTo(atMs)
        } else {
            // Back on screen: the clock resumes from this reading, and the time away is not counted.
            present = true
            lastSeenMs = maxOf(lastSeenMs, atMs)
        }
        if (progressSeconds != null && progressSeconds != progress) progressMovedMs = atMs
        if (progressSeconds != null) progress = progressSeconds
        progressShown = progressSeconds != null
        markEvent(atMs)
    }

    /** A scroll on this reel: proof it was on screen when the swipe began, and an event for the idle stop. */
    fun scrolled(atMs: Long) {
        if (!present) return
        extendTo(atMs)
        markEvent(atMs)
    }

    /** The capture app still holds the screen, with no new reading: a running clock keeps running. */
    fun inFront(atMs: Long) {
        if (present) extendTo(atMs)
    }

    /** The player left the screen. The clock stops where the reel was last confirmed on screen. */
    fun lost() {
        if (!present) return
        closeRun()
        present = false
    }

    private fun extendTo(atMs: Long) {
        lastSeenMs = maxOf(lastSeenMs, atMs)
        if (runStartMs == null) return
        val stop = stopMs()
        if (atMs <= stop) {
            runEndMs = maxOf(runEndMs, atMs)
        } else {
            runEndMs = maxOf(runEndMs, stop)
            closeRun()
        }
    }

    private fun markEvent(atMs: Long) {
        lastEventMs = maxOf(lastEventMs, atMs)
        if (atMs <= stopMs()) startRun(atMs) else closeRun()
    }

    /** When the clock stops on its own: idle with no event, or a shown position that stopped moving. */
    private fun stopMs(): Long {
        val idleStop = lastEventMs + idleStopMs
        return if (progressShown) minOf(idleStop, progressMovedMs + progressStallMs) else idleStop
    }

    private fun startRun(atMs: Long) {
        if (runStartMs != null) return
        runStartMs = atMs
        runEndMs = atMs
    }

    private fun closeRun() {
        val start = runStartMs ?: return
        creditedMs += (runEndMs - start).coerceAtLeast(0)
        runStartMs = null
    }
}
