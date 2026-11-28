package app.munin.recorder.service

/**
 * Bounds one walk of the accessibility tree, which runs on the main thread for every harvested event.
 *
 * Two limits: how many nodes the walk may visit (hidden ones included, since a visible node can sit
 * under a hidden container), and how many it may record. A walk that hits either stopped before seeing
 * the whole screen, so a deny marker could lie past where it stopped: such a walk is [cutShort] and
 * its screen is treated as refused rather than read.
 */
internal class WalkBudget(
    private val maxVisits: Int = MAX_VISITS,
    private val maxRecorded: Int = MAX_RECORDED,
) {
    var visits = 0
        private set

    /** The walk stopped before the end of the tree. */
    var cutShort = false
        private set

    /** Count one more node; false once the visit budget is spent, which cuts the walk short. */
    fun visit(): Boolean {
        if (visits >= maxVisits) {
            cutShort = true
            return false
        }
        visits++
        return true
    }

    /** Whether one more field may be recorded after [recorded]; false cuts the walk short. */
    fun mayRecord(recorded: Int): Boolean {
        if (recorded < maxRecorded) return true
        cutShort = true
        return false
    }

    companion object {
        /** Far above any player screen, low enough to keep a runaway tree off the main thread. */
        const val MAX_VISITS = 10_000

        /** Text nodes recorded per walk. A reel player shows a few dozen. */
        const val MAX_RECORDED = 600
    }
}
