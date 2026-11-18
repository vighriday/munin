package app.munin.feature.observability

import app.munin.core.model.AttentionSignals
import app.munin.core.model.DwellBucket
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.vault.CaptureSession
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant

class ConsumedGroupingTest {
    private fun session(
        id: String,
        app: SourceApp,
        startedAt: Long,
    ) = CaptureSession(
        id = SessionId("0198000$id-0000-7000-8000-000000000000"),
        sourceApp = app,
        packageName = "pkg",
        startedAtMs = startedAt,
        endedAtMs = null,
        reelCount = 0,
    )

    private fun span(
        id: String,
        sessionId: SessionId,
        enterAtMs: Long,
    ) = WatchSpan(
        id = WatchSpanId("0198aaa$id-0000-7000-8000-000000000000"),
        sessionId = sessionId,
        sourceApp = SourceApp.INSTAGRAM_REELS,
        enterAt = Instant.ofEpochMilli(enterAtMs),
        exitAt = Instant.ofEpochMilli(enterAtMs + 1000),
        dwellMs = 1000,
        loopCount = 0,
        wasReplayed = false,
        interacted = false,
        interactions = emptySet(),
        exitVelocity = 0f,
        contentHash = "h",
        attention =
            AttentionSignals(DwellBucket.BRIEF, false, false, 0.5f, 0f, 0.3f),
    )

    @Test
    fun `spans bucket under their session, reels newest-first`() {
        val ig = session("1", SourceApp.INSTAGRAM_REELS, startedAt = 1_000)
        val spans =
            listOf(
                span("a", ig.id, enterAtMs = 1_100),
                span("b", ig.id, enterAtMs = 1_500),
            )
        val state = ConsumedGrouping.group(listOf(ig), spans)
        val reels = state.groups.single().sessions.single().reels
        assertThat(reels.first().enterAt.toEpochMilli()).isEqualTo(1_500) // newest first
    }

    @Test
    fun `apps do not merge, and app order is by most-recent session`() {
        val ig = session("1", SourceApp.INSTAGRAM_REELS, startedAt = 1_000)
        val yt = session("2", SourceApp.YOUTUBE_SHORTS, startedAt = 9_000)
        val state = ConsumedGrouping.group(listOf(ig, yt), emptyList())
        assertThat(state.groups.map { it.appName })
            .containsExactly(SourceApp.YOUTUBE_SHORTS.name, SourceApp.INSTAGRAM_REELS.name)
            .inOrder() // YouTube first (more recent)
    }

    @Test
    fun `sessions within an app are newest-first`() {
        val early = session("1", SourceApp.INSTAGRAM_REELS, startedAt = 1_000)
        val late = session("2", SourceApp.INSTAGRAM_REELS, startedAt = 5_000)
        val state = ConsumedGrouping.group(listOf(early, late), emptyList())
        val sessions = state.groups.single().sessions
        assertThat(sessions.first().session.startedAtMs).isEqualTo(5_000)
    }

    @Test
    fun `an empty input yields no groups`() {
        assertThat(ConsumedGrouping.group(emptyList(), emptyList()).groups).isEmpty()
    }

    @Test
    fun `a session with no reels still appears`() {
        val ig = session("1", SourceApp.INSTAGRAM_REELS, startedAt = 1_000)
        val state = ConsumedGrouping.group(listOf(ig), emptyList())
        assertThat(state.groups.single().sessions.single().reels).isEmpty()
    }
}
