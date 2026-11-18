package app.munin.observability

/**
 * The on-device power budget guard. Munin commits to a soft daily
 * cap and an hourly rate cap on background compute; this is the pure accounting that enforces them,
 * so the scheduler can ask "may I run heavy work now?" before enqueuing a Tier-2 batch.
 *
 * Pure + deterministic (time and samples are passed in) → fully unit-testable with no device. The
 * ACTUAL battery-drain measurement (reading BatteryManager deltas) is the device-gated part that
 * feeds [recordDrain]; the budget arithmetic here is proven independent of it.
 */
class PowerBudget(
    private val dailyCapPercent: Double = DEFAULT_DAILY_CAP,
    private val hourlyCapPercent: Double = DEFAULT_HOURLY_CAP,
) {
    private data class Sample(val atMs: Long, val percent: Double)

    private val drains = ArrayDeque<Sample>()

    /**
     * Record an observed battery drain attributable to Munin background work, [percent] of full.
     * Inputs are sanitized: a negative delta (battery went UP while charging) contributes
     * 0, a single sample is capped at 100%, and a sample stamped in the future or absurdly stale is
     * dropped — so a junk BatteryManager delta on the long tail can't corrupt the accounting once a
     * live drain collector is wired to this.
     */
    fun recordDrain(
        atMs: Long,
        percent: Double,
        nowMs: Long = atMs,
    ) {
        if (atMs > nowMs + CLOCK_SKEW_MS) return // future-dated sample — reject
        if (atMs < nowMs - DAY_MS) return // older than the window — irrelevant
        val clamped = percent.coerceIn(0.0, 100.0)
        drains.addLast(Sample(atMs, clamped))
        // Keep only the last 24h so the window doesn't grow unbounded.
        val cutoff = atMs - DAY_MS
        while (drains.isNotEmpty() && drains.first().atMs < cutoff) drains.removeFirst()
    }

    /** Drain attributed in the last 24h. */
    fun dailyUsedPercent(nowMs: Long): Double = usedSince(nowMs - DAY_MS)

    /** Drain attributed in the last hour. */
    fun hourlyUsedPercent(nowMs: Long): Double = usedSince(nowMs - HOUR_MS)

    /**
     * Whether heavy background work may run now: both the daily and hourly caps must have headroom.
     * The scheduler consults this; if false, Tier-2 defers to the next window.
     */
    fun mayRunHeavyWork(nowMs: Long): Boolean =
        dailyUsedPercent(nowMs) < dailyCapPercent && hourlyUsedPercent(nowMs) < hourlyCapPercent

    private fun usedSince(sinceMs: Long): Double = drains.filter { it.atMs >= sinceMs }.sumOf { it.percent }

    companion object {
        const val DEFAULT_DAILY_CAP = 6.0 // %/day
        const val DEFAULT_HOURLY_CAP = 1.5 // %/hour
        private const val HOUR_MS = 60L * 60 * 1000
        private const val DAY_MS = 24L * HOUR_MS
        private const val CLOCK_SKEW_MS = 60L * 1000 // tolerate a minute of clock skew on sample stamps
    }
}
