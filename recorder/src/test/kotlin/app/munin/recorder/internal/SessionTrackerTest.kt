package app.munin.recorder.internal

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SessionTrackerTest {
    private var n = 0

    private fun tracker(gap: Long = 30_000L) =
        SessionTracker(gapMs = gap, idFactory = { SessionId("0198000${n++}-0000-7000-8000-000000000000") })

    @Test
    fun `first event starts a session`() {
        val t = tracker()
        val tick = t.onEvent(SourceApp.INSTAGRAM_REELS, atMs = 0)
        assertThat(tick.started).isTrue()
        assertThat(tick.session.sourceApp).isEqualTo(SourceApp.INSTAGRAM_REELS)
    }

    @Test
    fun `events within the gap stay in the same session`() {
        val t = tracker()
        val a = t.onEvent(SourceApp.INSTAGRAM_REELS, atMs = 0)
        val b = t.onEvent(SourceApp.INSTAGRAM_REELS, atMs = 5_000)
        assertThat(b.started).isFalse()
        assertThat(b.session.id).isEqualTo(a.session.id)
    }

    @Test
    fun `a gap larger than threshold starts a new session`() {
        val t = tracker(gap = 30_000L)
        val a = t.onEvent(SourceApp.INSTAGRAM_REELS, atMs = 0)
        val b = t.onEvent(SourceApp.INSTAGRAM_REELS, atMs = 40_000)
        assertThat(b.started).isTrue()
        assertThat(b.session.id).isNotEqualTo(a.session.id)
        assertThat(b.previousEnded?.id).isEqualTo(a.session.id)
    }

    @Test
    fun `switching apps starts a new session immediately`() {
        val t = tracker()
        val a = t.onEvent(SourceApp.INSTAGRAM_REELS, atMs = 0)
        val b = t.onEvent(SourceApp.YOUTUBE_SHORTS, atMs = 1_000)
        assertThat(b.started).isTrue()
        assertThat(b.session.sourceApp).isEqualTo(SourceApp.YOUTUBE_SHORTS)
        assertThat(b.previousEnded?.id).isEqualTo(a.session.id)
    }

    @Test
    fun `end closes the active session`() {
        val t = tracker()
        t.onEvent(SourceApp.INSTAGRAM_REELS, atMs = 0)
        val ended = t.end()
        assertThat(ended).isNotNull()
        assertThat(t.current).isNull()
    }
}
