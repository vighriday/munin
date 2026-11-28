package app.munin.recorder.adapters

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.recorder.A11yEventType
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeBounds
import app.munin.recorder.NodeField
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Audit P1-4: a held swipe puts two reels on screen. Creator and caption must both come from the reel
 * that fills most of the screen, never one from each.
 */
class InstagramMidSwipeTest {
    private val adapter = InstagramReelsAdapter()
    private val pkg = "com.instagram.android"

    private fun page(
        creator: String,
        caption: String,
        top: Int,
        bottom: Int,
    ) = listOf(
        NodeField(
            viewId = "$pkg:id/clips_media_component",
            contentDesc = "Reel by $creator. Double tap to play or pause.",
            bounds = NodeBounds(0, top, 1_080, bottom),
        ),
        NodeField(
            viewId = "$pkg:id/clips_author_username",
            text = creator,
            bounds = NodeBounds(40, bottom - 260, 400, bottom - 200),
        ),
        NodeField(viewId = null, text = caption, bounds = NodeBounds(40, bottom - 190, 1_000, bottom - 120)),
    )

    private fun snapshot(fields: List<NodeField>) =
        CaptureSnapshot(
            sourceApp = SourceApp.INSTAGRAM_REELS,
            packageName = pkg,
            eventType = A11yEventType.SCROLLED,
            fields = fields,
            timestampMs = 1_000L,
            sessionId = SessionId.new(),
        )

    @Test
    fun `mid-swipe, creator and caption come from the reel that fills the screen`() {
        val leaving =
            page("old.creator", "The reel being left has a much longer caption", top = 0, bottom = 700)
        val arriving = page("new.creator", "Crispy garlic noodles", top = 700, bottom = 2_400)

        val obs = adapter.observe(snapshot(leaving + arriving))

        assertThat(obs?.creatorHandle).isEqualTo("new.creator")
        assertThat(obs?.caption).isEqualTo("Crispy garlic noodles")
    }

    @Test
    fun `a single reel with positions reads as before`() {
        val obs = adapter.observe(snapshot(page("new.creator", "Crispy garlic noodles", top = 0, bottom = 2_400)))

        assertThat(obs?.creatorHandle).isEqualTo("new.creator")
        assertThat(obs?.caption).isEqualTo("Crispy garlic noodles")
    }
}
