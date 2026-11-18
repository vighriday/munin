package app.munin.feature.reflection

import app.munin.core.model.WatchSpan

/**
 * The this-week-vs-last-week difference ("What Changed This Week"). Honest deltas over recorded
 * signals only — watch time, reel count, and which creators entered or dropped out. No inference.
 */
data class WeeklyComparison(
    val thisWeekMs: Long,
    val lastWeekMs: Long,
    val watchTimeDeltaMs: Long,
    val reelCountDelta: Int,
    val newCreators: List<String>,
    val droppedCreators: List<String>,
)

/** Pure comparison of two windows of spans — JVM-testable, no clock, no DB. */
object WeeklyDelta {
    fun compare(
        thisWeek: List<WatchSpan>,
        lastWeek: List<WatchSpan>,
    ): WeeklyComparison {
        val thisMs = thisWeek.sumOf { it.dwellMs }
        val lastMs = lastWeek.sumOf { it.dwellMs }
        val thisCreators = thisWeek.mapNotNull { it.creatorHandle?.takeIf { h -> h.isNotBlank() } }.toSet()
        val lastCreators = lastWeek.mapNotNull { it.creatorHandle?.takeIf { h -> h.isNotBlank() } }.toSet()
        return WeeklyComparison(
            thisWeekMs = thisMs,
            lastWeekMs = lastMs,
            watchTimeDeltaMs = thisMs - lastMs,
            reelCountDelta = thisWeek.size - lastWeek.size,
            newCreators = (thisCreators - lastCreators).sorted(),
            droppedCreators = (lastCreators - thisCreators).sorted(),
        )
    }
}
