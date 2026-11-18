package app.munin.feature.reflection

import app.munin.core.model.AttentionSignals
import app.munin.core.model.DwellBucket
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant

class WeeklyDeltaTest {
    private fun span(
        id: String,
        creator: String?,
        dwellMs: Long,
    ) = WatchSpan(
        id = WatchSpanId(id),
        sessionId = SessionId("s"),
        sourceApp = SourceApp.INSTAGRAM_REELS,
        enterAt = Instant.EPOCH,
        exitAt = Instant.EPOCH.plusMillis(dwellMs),
        dwellMs = dwellMs,
        loopCount = 0,
        wasReplayed = false,
        interacted = false,
        interactions = emptySet(),
        exitVelocity = 0f,
        contentHash = id,
        creatorHandle = creator,
        captionText = null,
        isAd = false,
        attention = AttentionSignals(DwellBucket.ENGAGED, false, false, 1f, 0f, 0.5f),
    )

    @Test
    fun `compare computes watch-time delta and new-or-dropped creators`() {
        val thisWeek = listOf(span("1", "alice", 3_000), span("2", "carol", 1_000))
        val lastWeek = listOf(span("3", "alice", 5_000), span("4", "bob", 1_000))

        val c = WeeklyDelta.compare(thisWeek, lastWeek)

        assertThat(c.thisWeekMs).isEqualTo(4_000)
        assertThat(c.lastWeekMs).isEqualTo(6_000)
        assertThat(c.watchTimeDeltaMs).isEqualTo(-2_000)
        assertThat(c.reelCountDelta).isEqualTo(0)
        assertThat(c.newCreators).containsExactly("carol") // in this week, not last
        assertThat(c.droppedCreators).containsExactly("bob") // in last week, not this
    }

    @Test
    fun `two empty weeks compare to zero`() {
        val c = WeeklyDelta.compare(emptyList(), emptyList())
        assertThat(c.watchTimeDeltaMs).isEqualTo(0)
        assertThat(c.newCreators).isEmpty()
        assertThat(c.droppedCreators).isEmpty()
    }
}
