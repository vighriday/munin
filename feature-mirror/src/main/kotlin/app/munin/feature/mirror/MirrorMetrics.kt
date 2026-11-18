package app.munin.feature.mirror

import app.munin.core.model.DwellBucket
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import java.time.ZoneId

/**
 * The Attention Mirror's descriptive metrics (under-claim rule: never assert beyond the evidence).
 *
 * Every number here is a HONEST aggregate computed directly from persisted [WatchSpan] signals —
 * dwell, loops, replays, creator, time-of-day. There is deliberately NO mood/valence/topic
 * inference: those need models that do not yet run on-device, and inventing them would be exactly
 * the over-claim the Mirror is meant to avoid. Topic dominance is surfaced as an explicit
 * "needs extraction" gap, not a fabricated chart.
 *
 * Pure over its input list, so the whole Mirror is unit-testable on the JVM with synthetic spans —
 * no DB, no Android, no ML.
 */
object MirrorMetrics {
    private const val TOP_CREATORS = 5
    private const val LATE_NIGHT_START_HOUR = 0
    private const val LATE_NIGHT_END_HOUR = 5
    private const val RABBIT_HOLE_MIN = 3

    fun compute(
        spans: List<WatchSpan>,
        zone: ZoneId = ZoneId.systemDefault(),
        knowledgeYield: Int = 0,
    ): MirrorReport {
        if (spans.isEmpty()) return MirrorReport.EMPTY

        val totalDwellMs = spans.sumOf { it.dwellMs }
        val replayed = spans.count { it.wasReplayed }
        val ads = spans.count { it.isAd }
        val histogram = hourHistogram(spans, zone)

        return MirrorReport(
            spanCount = spans.size,
            totalDwellMs = totalDwellMs,
            replayRate = replayed.toFloat() / spans.size,
            adRate = ads.toFloat() / spans.size,
            avgAttention = spans.map { it.attention.score }.average().toFloat(),
            topCreators = topCreators(spans),
            hourHistogram = histogram,
            dwellDistribution = dwellDistribution(spans),
            lateNightShare = lateNightShare(spans, zone),
            perAppSplit = perAppSplit(spans),
            peakHour = peakHour(histogram),
            rabbitHoles = rabbitHoles(spans),
            knowledgeYieldRate = knowledgeYield.toFloat() / spans.size,
        )
    }

    /** Total dwell (ms) per source app — where the window's attention actually went. */
    private fun perAppSplit(spans: List<WatchSpan>): Map<SourceApp, Long> =
        spans.groupBy { it.sourceApp }.mapValues { (_, group) -> group.sumOf { it.dwellMs } }

    /** The busiest hour-of-day, or null when the histogram is empty (nothing to peak). */
    private fun peakHour(histogram: List<Int>): Int? {
        val max = histogram.maxOrNull() ?: return null
        return if (max == 0) null else histogram.indexOf(max)
    }

    /**
     * Same-creator binges: a run of >= [RABBIT_HOLE_MIN] CONSECUTIVE spans (in enter-time order) with
     * the same non-blank creator handle. Real runs only — no topic inference.
     */
    private fun rabbitHoles(spans: List<WatchSpan>): List<RabbitHole> {
        val ordered = spans.sortedBy { it.enterAt }
        val holes = mutableListOf<RabbitHole>()
        var runHandle: String? = null
        var runSpans = mutableListOf<WatchSpan>()

        fun flush() {
            val handle = runHandle
            if (handle != null && runSpans.size >= RABBIT_HOLE_MIN) {
                holes += RabbitHole("creator", handle, runSpans.size, runSpans.sumOf { it.dwellMs })
            }
        }
        for (span in ordered) {
            val handle = span.creatorHandle?.takeIf { it.isNotBlank() }
            if (handle != null && handle == runHandle) {
                runSpans += span
            } else {
                flush()
                runHandle = handle
                runSpans = if (handle != null) mutableListOf(span) else mutableListOf()
            }
        }
        flush()
        return holes
    }

    /** Creators ranked by watch count, tie-broken by total dwell. "Creator dominance." */
    private fun topCreators(spans: List<WatchSpan>): List<CreatorShare> =
        spans
            .filter { !it.creatorHandle.isNullOrBlank() }
            .groupBy { it.creatorHandle!! }
            .map { (handle, group) ->
                CreatorShare(
                    handle = handle,
                    watchCount = group.size,
                    totalDwellMs = group.sumOf { it.dwellMs },
                )
            }
            .sortedWith(compareByDescending<CreatorShare> { it.watchCount }.thenByDescending { it.totalDwellMs })
            .take(TOP_CREATORS)

    /** Spans per hour-of-day (0–23) in the given zone. Reveals late-night velocity spikes. */
    private fun hourHistogram(
        spans: List<WatchSpan>,
        zone: ZoneId,
    ): List<Int> {
        val buckets = IntArray(HOURS_PER_DAY)
        spans.forEach { buckets[it.enterAt.atZone(zone).hour]++ }
        return buckets.toList()
    }

    private fun dwellDistribution(spans: List<WatchSpan>): Map<DwellBucket, Int> =
        spans.groupingBy { it.attention.dwellBucket }.eachCount()

    /** Fraction of watches that landed in the 00:00–05:00 window (doomscroll proxy). */
    private fun lateNightShare(
        spans: List<WatchSpan>,
        zone: ZoneId,
    ): Float {
        val lateNight =
            spans.count {
                val h = it.enterAt.atZone(zone).hour
                h in LATE_NIGHT_START_HOUR..LATE_NIGHT_END_HOUR
            }
        return lateNight.toFloat() / spans.size
    }

    private const val HOURS_PER_DAY = 24
}
