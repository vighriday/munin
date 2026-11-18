package app.munin.feature.mirror

import app.munin.core.model.AttentionSignals
import app.munin.core.model.DwellBucket
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Proves the Mirror's descriptive aggregates are correct and honest over synthetic spans —
 * pure JVM, no DB, no Android. Also pins the no-fabrication contract: topicsAvailable stays false.
 */
class MirrorMetricsTest {
    private val utc = ZoneId.of("UTC")

    private fun span(
        id: String,
        creator: String?,
        hourUtc: Int,
        dwellMs: Long,
        replayed: Boolean = false,
        isAd: Boolean = false,
        bucket: DwellBucket = DwellBucket.ENGAGED,
        score: Float = 0.5f,
        sourceApp: SourceApp = SourceApp.INSTAGRAM_REELS,
        memoryId: app.munin.core.model.MemoryId? = null,
    ): WatchSpan {
        val enter = ZonedDateTime.of(2026, 7, 13, hourUtc, 0, 0, 0, utc).toInstant()
        return WatchSpan(
            id = WatchSpanId(id),
            sessionId = SessionId("s1"),
            sourceApp = sourceApp,
            enterAt = enter,
            exitAt = enter.plusMillis(dwellMs),
            dwellMs = dwellMs,
            loopCount = if (replayed) 2 else 0,
            wasReplayed = replayed,
            interacted = false,
            interactions = emptySet(),
            exitVelocity = 0f,
            contentHash = "h-$id",
            creatorHandle = creator,
            captionText = null,
            isAd = isAd,
            attention =
                AttentionSignals(
                    dwellBucket = bucket,
                    wasReplayed = replayed,
                    interacted = false,
                    deviceStillness = 1f,
                    exitVelocity = 0f,
                    score = score,
                ),
            memoryId = memoryId,
        )
    }

    @Test
    fun `empty spans give the empty report`() {
        val report = MirrorMetrics.compute(emptyList(), utc)
        assertThat(report.isEmpty).isTrue()
        assertThat(report).isEqualTo(MirrorReport.EMPTY)
    }

    @Test
    fun `creator dominance ranks by watch count then dwell`() {
        val spans =
            listOf(
                span("1", "alice", 10, 1_000),
                span("2", "alice", 11, 2_000),
                span("3", "bob", 12, 9_000),
            )
        val report = MirrorMetrics.compute(spans, utc)

        assertThat(report.topCreators.map { it.handle }).containsExactly("alice", "bob").inOrder()
        assertThat(report.topCreators.first().watchCount).isEqualTo(2)
        assertThat(report.topCreators.first().totalDwellMs).isEqualTo(3_000)
    }

    @Test
    fun `rates and late-night share are honest fractions`() {
        // span 1 = late-night (02h) + replayed; span 2 = daytime + ad; spans 3-4 = plain daytime.
        val spans =
            listOf(
                span("1", "a", 2, 1_000, replayed = true),
                span("2", "b", 14, 1_000, isAd = true),
                span("3", "c", 15, 1_000),
                span("4", "d", 16, 1_000),
            )
        val report = MirrorMetrics.compute(spans, utc)

        assertThat(report.spanCount).isEqualTo(4)
        assertThat(report.replayRate).isEqualTo(0.25f)
        assertThat(report.adRate).isEqualTo(0.25f)
        assertThat(report.lateNightShare).isEqualTo(0.25f)
        assertThat(report.totalDwellMs).isEqualTo(4_000)
    }

    @Test
    fun `hour histogram buckets spans by entry hour`() {
        val spans = listOf(span("1", "a", 3, 500), span("2", "b", 3, 500), span("3", "c", 20, 500))
        val report = MirrorMetrics.compute(spans, utc)

        assertThat(report.hourHistogram).hasSize(24)
        assertThat(report.hourHistogram[3]).isEqualTo(2)
        assertThat(report.hourHistogram[20]).isEqualTo(1)
        assertThat(report.hourHistogram.sum()).isEqualTo(3)
    }

    @Test
    fun `dwell distribution counts buckets`() {
        val spans =
            listOf(
                span("1", "a", 10, 100, bucket = DwellBucket.SKIPPED),
                span("2", "b", 10, 100, bucket = DwellBucket.DEEP),
                span("3", "c", 10, 100, bucket = DwellBucket.DEEP),
            )
        val report = MirrorMetrics.compute(spans, utc)

        assertThat(report.dwellDistribution[DwellBucket.DEEP]).isEqualTo(2)
        assertThat(report.dwellDistribution[DwellBucket.SKIPPED]).isEqualTo(1)
    }

    @Test
    fun `topics are never fabricated`() {
        val report = MirrorMetrics.compute(listOf(span("1", "a", 10, 100)), utc)
        assertThat(report.topicsAvailable).isFalse()
    }

    @Test
    fun `per-app split sums dwell by source app`() {
        val spans =
            listOf(
                span("1", "a", 10, 1_000, sourceApp = SourceApp.INSTAGRAM_REELS),
                span("2", "b", 10, 2_000, sourceApp = SourceApp.INSTAGRAM_REELS),
                span("3", "c", 10, 5_000, sourceApp = SourceApp.YOUTUBE_SHORTS),
            )
        val report = MirrorMetrics.compute(spans, utc)
        assertThat(report.perAppSplit[SourceApp.INSTAGRAM_REELS]).isEqualTo(3_000)
        assertThat(report.perAppSplit[SourceApp.YOUTUBE_SHORTS]).isEqualTo(5_000)
    }

    @Test
    fun `peak hour is the busiest bucket`() {
        val spans = listOf(span("1", "a", 22, 100), span("2", "b", 22, 100), span("3", "c", 9, 100))
        assertThat(MirrorMetrics.compute(spans, utc).peakHour).isEqualTo(22)
    }

    @Test
    fun `a run of 3+ consecutive same-creator spans is a rabbit hole`() {
        val spans =
            listOf(
                span("1", "deep", 10, 1_000),
                span("2", "deep", 11, 1_000),
                span("3", "deep", 12, 1_000),
                span("4", "other", 13, 1_000),
            )
        val report = MirrorMetrics.compute(spans, utc)
        assertThat(report.rabbitHoles).hasSize(1)
        assertThat(report.rabbitHoles.first().label).isEqualTo("deep")
        assertThat(report.rabbitHoles.first().spanCount).isEqualTo(3)
        assertThat(report.rabbitHoles.first().totalDwellMs).isEqualTo(3_000)
    }

    @Test
    fun `a run shorter than 3 is not a rabbit hole`() {
        val spans = listOf(span("1", "x", 10, 100), span("2", "x", 11, 100), span("3", "y", 12, 100))
        assertThat(MirrorMetrics.compute(spans, utc).rabbitHoles).isEmpty()
    }

    @Test
    fun `knowledge yield rate is memories-over-spans`() {
        val spans =
            listOf(span("1", "a", 10, 100), span("2", "b", 11, 100), span("3", "c", 12, 100), span("4", "d", 13, 100))
        // 1 of 4 watched reels produced a memory → 0.25.
        assertThat(MirrorMetrics.compute(spans, utc, knowledgeYield = 1).knowledgeYieldRate).isEqualTo(0.25f)
    }
}
