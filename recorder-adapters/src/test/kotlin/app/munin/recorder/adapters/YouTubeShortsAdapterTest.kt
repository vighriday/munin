package app.munin.recorder.adapters

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.recorder.A11yEventType
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeField
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Fixtures are **SYNTHETIC** (constructed from YouTube's known Shorts content-descriptions), NOT
 * "captured live". See InstagramReelsAdapterTest for why the
 * honest label matters.
 */
class YouTubeShortsAdapterTest {
    private val adapter = YouTubeShortsAdapter()
    private val pkg = "com.google.android.youtube"

    private fun snapshot(fields: List<NodeField>) =
        CaptureSnapshot(
            sourceApp = SourceApp.YOUTUBE_SHORTS,
            packageName = pkg,
            eventType = A11yEventType.WINDOW_CONTENT,
            fields = fields,
            timestampMs = 2_000L,
            sessionId = SessionId.new(),
        )

    private fun desc(value: String) = NodeField(viewId = null, text = null, contentDesc = value)

    private fun shortsPlayerFields() =
        listOf(
            desc("Go to channel @SampleChannel-"),
            desc("Subscribe to @SampleChannel-."),
            desc("ranked 500iq clutch gameplay #gaming #gamingclips"),
            desc("like this video along with 650 other people"),
            desc("View 6 comments"),
            desc("0 minutes 5 seconds of 0 minutes 32 seconds"),
            NodeField(viewId = "$pkg:id/reel_progress_bar", text = null, contentDesc = "Video Progress"),
        )

    @Test
    fun `parses creator caption likes comments and watch progress from a real short`() {
        val obs = adapter.observe(snapshot(shortsPlayerFields()))
        assertThat(obs).isNotNull()
        assertThat(obs!!.creatorHandle).isEqualTo("@SampleChannel-")
        assertThat(obs.caption).contains("ranked 500iq clutch")
        assertThat(obs.likeCount).isEqualTo(650)
        assertThat(obs.commentCount).isEqualTo(6)
        assertThat(obs.watchedSeconds).isEqualTo(5)
        assertThat(obs.totalSeconds).isEqualTo(32)
        assertThat(obs.isBoundary).isTrue()
    }

    @Test
    fun `distinct shorts get distinct boundary keys`() {
        val a = adapter.observe(snapshot(shortsPlayerFields()))!!
        val second =
            listOf(
                desc("Go to channel @OtherChannel"),
                desc("cooking hack you never knew"),
                NodeField(viewId = "$pkg:id/reel_progress_bar", text = null, contentDesc = "Video Progress"),
            )
        val b = adapter.observe(snapshot(second))!!
        assertThat(b.boundaryKey).isNotEqualTo(a.boundaryKey)
    }

    // --- PRIVACY ---

    @Test
    fun `youtube home (no shorts player, no channel desc) captures nothing`() {
        val home =
            listOf(
                desc("Home"),
                desc("Subscriptions: New content is available"),
                desc("Search"),
            )
        assertThat(adapter.observe(snapshot(home))).isNull()
    }

    @Test
    fun `empty snapshot captures nothing`() {
        assertThat(adapter.observe(snapshot(emptyList()))).isNull()
    }

    // ── The boundary key must be stable as the caption content-desc mutates ──

    @Test
    fun `the same short keeps one boundary key as its caption expands and time churns`() {
        // As the Shorts player renders, the caption desc grows ("…more" → full text) and relative-time
        // tokens churn. The key must NOT change, or one Short splits into phantom reels.
        // Same underlying caption; only the volatile trailing chrome differs ("…more" vs a churned
        // relative-time token). Normalization must collapse both to the same stable core.
        val a =
            shortsPlayerFields().filterNot { it.value?.startsWith("ranked") == true } +
                desc("ranked 500iq clutch gameplay #gaming …more")
        val b =
            shortsPlayerFields().filterNot { it.value?.startsWith("ranked") == true } +
                desc("ranked 500iq clutch gameplay #gaming 2h")

        val keyA = adapter.observe(snapshot(a))?.boundaryKey
        val keyB = adapter.observe(snapshot(b))?.boundaryKey
        assertThat(keyA).isNotNull()
        assertThat(keyB).isEqualTo(keyA) // normalized → one stable key, no phantom reels
    }

    // ── Case-insensitive channel-prefix strip; degrade to no-creator on mismatch ──

    @Test
    fun `a lowercased go-to-channel desc does not leak chrome into the creator handle`() {
        val fields =
            shortsPlayerFields().filterNot { it.value?.startsWith("Go to channel") == true } +
                desc("go to channel @lowercasehandle")
        val obs = adapter.observe(snapshot(fields))
        // Either the prefix is stripped case-insensitively → clean handle, or (never) the raw chrome.
        assertThat(obs?.creatorHandle ?: "").doesNotContain("go to channel")
    }
}
