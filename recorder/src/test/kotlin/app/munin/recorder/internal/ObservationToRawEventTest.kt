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
    fun `a keyed observation is a sighting carrying creator, caption and position`() {
        val events = bridge.toEvents(obs("k1").copy(watchedSeconds = 7), A11yEventType.WINDOW_CONTENT)
        val seen = events.filterIsInstance<RawEvent.PlayerSeen>().single()
        assertThat(seen.contentHash).isEqualTo("k1")
        assertThat(seen.node?.creatorHandle).isEqualTo("@x")
        assertThat(seen.node?.captionText).isEqualTo("cap")
        assertThat(seen.progressSeconds).isEqualTo(7)
    }

    @Test
    fun `every reading of the same reel is reported, so its clock can keep running`() {
        val first = bridge.toEvents(obs("k1"), A11yEventType.WINDOW_CONTENT)
        val again = bridge.toEvents(obs("k1"), A11yEventType.WINDOW_CONTENT)
        assertThat(first.filterIsInstance<RawEvent.PlayerSeen>()).hasSize(1)
        assertThat(again.filterIsInstance<RawEvent.PlayerSeen>()).hasSize(1)
    }

    @Test
    fun `an observation without a reel key is no sighting`() {
        val events = bridge.toEvents(obs("k1").copy(boundaryKey = null), A11yEventType.WINDOW_CONTENT)
        assertThat(events).isEmpty()
    }

    @Test
    fun `a scroll is reported before the sighting, as a possible exit that closes nothing by itself`() {
        val events = bridge.toEvents(obs("k1"), A11yEventType.SCROLLED)
        assertThat(events.first()).isInstanceOf(RawEvent.Scroll::class.java)
        assertThat(events.last()).isInstanceOf(RawEvent.PlayerSeen::class.java)
    }

    @Test
    fun `interaction label mapping`() {
        assertThat(interactionOf("Like")).isNotNull()
        assertThat(interactionOf("Add to Saved")).isNotNull()
        assertThat(interactionOf("random")).isNull()
    }
}
