package app.munin.recorder.adapters

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.recorder.A11yEventType
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeField
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * What the YouTube adapter takes as the creator and the caption when the player shares the screen with
 * controls, menus, readouts and other people's handles (audit P1-11 and P1-12).
 */
class YouTubeShortsCaptionTest {
    private val adapter = YouTubeShortsAdapter()
    private val pkg = "com.google.android.youtube"

    private fun desc(value: String) = NodeField(viewId = null, contentDesc = value)

    private fun short(
        caption: String,
        vararg extra: NodeField,
        channel: String = "Go to channel @chefdaily",
    ) = CaptureSnapshot(
        sourceApp = SourceApp.YOUTUBE_SHORTS,
        packageName = pkg,
        eventType = A11yEventType.WINDOW_CONTENT,
        fields =
            listOf(
                NodeField(viewId = "$pkg:id/reel_progress_bar", contentDesc = "Video progress"),
                desc(channel),
                desc(caption),
            ) + extra,
        timestampMs = 2_000L,
        sessionId = SessionId.new(),
    )

    @Test
    fun `P1-11 a button label is never the caption`() {
        val snapshot =
            short(
                "Pasta night",
                NodeField(
                    viewId = null,
                    contentDesc = "Don't recommend this channel",
                    className = "android.widget.Button",
                ),
                NodeField(viewId = null, text = "Dislike this video", className = "android.widget.ImageButton"),
            )
        assertThat(adapter.observe(snapshot)?.caption).isEqualTo("Pasta night")
    }

    @Test
    fun `P1-11 a playback readout is never the caption, in any language`() {
        listOf(
            "0 minutes 1 second of 0 minutes 32 seconds",
            "0 minutos 1 segundo de 0 minutos 32 segundos",
            "0 मिनट 1 सेकंड में से 0 मिनट 32 सेकंड",
        ).forEach { readout ->
            assertThat(adapter.observe(short("Pasta night", desc(readout)))?.caption).isEqualTo("Pasta night")
        }
    }

    @Test
    fun `P1-12 a caption that mentions someone keeps its text and the real creator`() {
        val obs = adapter.observe(short("Try this pasta with @audit_friend tonight"))
        assertThat(obs?.caption).isEqualTo("Try this pasta with @audit_friend tonight")
        assertThat(obs?.creatorHandle).isEqualTo("@chefdaily")
    }

    @Test
    fun `P1-12 a mention drawn before the channel does not become the creator`() {
        val snapshot =
            CaptureSnapshot(
                sourceApp = SourceApp.YOUTUBE_SHORTS,
                packageName = pkg,
                eventType = A11yEventType.WINDOW_CONTENT,
                fields =
                    listOf(
                        NodeField(viewId = "$pkg:id/reel_progress_bar", contentDesc = "Video progress"),
                        desc("@friend and I tried the viral pasta"),
                        desc("Go to channel @chefdaily"),
                    ),
                timestampMs = 2_000L,
                sessionId = SessionId.new(),
            )
        val obs = adapter.observe(snapshot)
        assertThat(obs?.creatorHandle).isEqualTo("@chefdaily")
        assertThat(obs?.caption).isEqualTo("@friend and I tried the viral pasta")
    }

    @Test
    fun `P1-12 a subscribe label gives the handle without its full stop`() {
        val obs = adapter.observe(short("Pasta night", channel = "Subscribe to @chef."))
        assertThat(obs?.creatorHandle).isEqualTo("@chef")
    }
}
