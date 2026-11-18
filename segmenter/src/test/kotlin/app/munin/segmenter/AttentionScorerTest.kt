package app.munin.segmenter

import app.munin.core.model.DwellBucket
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AttentionScorerTest {
    private val scorer = AttentionScorer(SegmenterConfig.DEFAULT)

    @Test
    fun `score is bounded to 0 and 1`() {
        val maxed =
            scorer.score(
                dwellMs = 60_000,
                loopCount = 5,
                wasReplayed = true,
                interacted = true,
                exitVelocity = 0f,
                deviceStillness = 1f,
            )
        assertThat(maxed.score).isAtMost(1f)
        assertThat(maxed.score).isAtLeast(0f)
    }

    @Test
    fun `a deep, replayed, interacted, still reel scores near the top`() {
        val s =
            scorer.score(
                dwellMs = 30_000,
                loopCount = 3,
                wasReplayed = true,
                interacted = true,
                exitVelocity = 0f,
                deviceStillness = 1f,
            )
        assertThat(s.score).isAtLeast(0.9f)
        assertThat(s.dwellBucket).isEqualTo(DwellBucket.DEEP)
    }

    @Test
    fun `a fast-flicked skip scores near the bottom`() {
        val s =
            scorer.score(
                dwellMs = 400,
                loopCount = 0,
                wasReplayed = false,
                interacted = false,
                exitVelocity = 5_000f,
                deviceStillness = 0.2f,
            )
        assertThat(s.score).isAtMost(0.15f)
        assertThat(s.dwellBucket).isEqualTo(DwellBucket.SKIPPED)
    }

    @Test
    fun `interaction raises the score over an identical non-interacted reel`() {
        fun s(interacted: Boolean) =
            scorer.score(
                dwellMs = 5_000,
                loopCount = 0,
                wasReplayed = false,
                interacted = interacted,
                exitVelocity = 1_000f,
                deviceStillness = 0.5f,
            ).score
        assertThat(s(true)).isGreaterThan(s(false))
    }

    @Test
    fun `dwell buckets map at the configured thresholds`() {
        assertThat(scorer.bucketOf(500)).isEqualTo(DwellBucket.SKIPPED)
        assertThat(scorer.bucketOf(2_000)).isEqualTo(DwellBucket.BRIEF)
        assertThat(scorer.bucketOf(10_000)).isEqualTo(DwellBucket.ENGAGED)
        assertThat(scorer.bucketOf(30_000)).isEqualTo(DwellBucket.DEEP)
    }
}
