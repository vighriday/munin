package app.munin.feature.mirror

import app.munin.core.model.DwellBucket
import app.munin.core.model.SourceApp

/** A stored topic and how many of the window's reels carry it. */
data class TopicShare(
    val topic: String,
    val reels: Int,
)

/** A creator's share of the user's attention. */
data class CreatorShare(
    val handle: String,
    val watchCount: Int,
    val totalDwellMs: Long,
)

/**
 * A detected binge — a run of consecutive watches on the same creator. Kind is "creator" only:
 * topic isn't carried on a [app.munin.core.model.WatchSpan], so a topic-based rabbit hole would
 * require fabrication or a join — the Mirror stays honest to what the span actually records.
 */
data class RabbitHole(
    val kind: String,
    val label: String,
    val spanCount: Int,
    val totalDwellMs: Long,
)

/**
 * The Mirror's honest, descriptive picture of a window of attention. Contains only measured
 * aggregates; no inferred mood. [topics] are the topics extraction stored on the reels in this window,
 * counted, never guessed: empty when none of them has one, and the screen then shows no topic section.
 */
data class MirrorReport(
    val spanCount: Int,
    val totalDwellMs: Long,
    val replayRate: Float,
    val adRate: Float,
    val avgAttention: Float,
    val topCreators: List<CreatorShare>,
    /** 24 ints, index = hour-of-day, value = spans entered in that hour. */
    val hourHistogram: List<Int>,
    val dwellDistribution: Map<DwellBucket, Int>,
    val lateNightShare: Float,
    /** Total dwell (ms) per source app — the "where your attention went" split. */
    val perAppSplit: Map<SourceApp, Long> = emptyMap(),
    /** Busiest hour-of-day (0–23), or null when there is nothing to peak. */
    val peakHour: Int? = null,
    /** Detected same-creator binges in this window. */
    val rabbitHoles: List<RabbitHole> = emptyList(),
    /** Fraction of watched reels that produced a persisted Memory Object (knowledge yield). */
    val knowledgeYieldRate: Float = 0f,
    /** The stored topics of the reels in this window, most common first. */
    val topics: List<TopicShare> = emptyList(),
) {
    val isEmpty: Boolean get() = spanCount == 0

    companion object {
        val EMPTY =
            MirrorReport(
                spanCount = 0,
                totalDwellMs = 0,
                replayRate = 0f,
                adRate = 0f,
                avgAttention = 0f,
                topCreators = emptyList(),
                hourHistogram = List(24) { 0 },
                dwellDistribution = emptyMap(),
                lateNightShare = 0f,
            )
    }
}
