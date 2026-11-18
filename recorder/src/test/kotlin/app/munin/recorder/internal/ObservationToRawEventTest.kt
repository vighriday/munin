package app.munin.recorder.internal

import app.munin.core.model.RawEvent
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.recorder.A11yEventType
import app.munin.recorder.ReelObservation
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ObservationToRawEventTest {
    private val bridge = ObservationToRawEvent()
    private val session = SessionId.new()

    private fun obs(
        key: String,
        creator: String = "@x",
        caption: String = "cap",
    ) = ReelObservation(
        sourceApp = SourceApp.INSTAGRAM_REELS,
        sessionId = session,
        atMs = 1_000,
        creatorHandle = creator,
        caption = caption,
        isBoundary = true,
        boundaryKey = key,
    )

    @Test
    fun `a new boundary key emits ContentAppeared carrying creator and caption`() {
        val events = bridge.toEvents(obs("k1"), A11yEventType.WINDOW_CONTENT, lastBoundaryKey = null)
        val appeared = events.filterIsInstance<RawEvent.ContentAppeared>().single()
        assertThat(appeared.contentHash).isEqualTo("k1")
        assertThat(appeared.node?.creatorHandle).isEqualTo("@x")
        assertThat(appeared.node?.captionText).isEqualTo("cap")
    }

    @Test
    fun `the same boundary key does not re-emit ContentAppeared`() {
        val events = bridge.toEvents(obs("k1"), A11yEventType.WINDOW_CONTENT, lastBoundaryKey = "k1")
        assertThat(events.filterIsInstance<RawEvent.ContentAppeared>()).isEmpty()
    }

    @Test
    fun `a scroll event emits a Scroll that closes the reel`() {
        val events = bridge.toEvents(obs("k1"), A11yEventType.SCROLLED, lastBoundaryKey = "k1")
        assertThat(events.filterIsInstance<RawEvent.Scroll>()).hasSize(1)
    }

    @Test
    fun `nextBoundaryKey advances on a new reel and holds otherwise`() {
        assertThat(bridge.nextBoundaryKey(obs("k2"), lastBoundaryKey = "k1")).isEqualTo("k2")
        val noKey = obs("k1").copy(boundaryKey = null)
        assertThat(bridge.nextBoundaryKey(noKey, lastBoundaryKey = "k1")).isEqualTo("k1")
    }

    @Test
    fun `interaction label mapping`() {
        assertThat(interactionOf("Like")).isNotNull()
        assertThat(interactionOf("Add to Saved")).isNotNull()
        assertThat(interactionOf("random")).isNull()
    }
}
