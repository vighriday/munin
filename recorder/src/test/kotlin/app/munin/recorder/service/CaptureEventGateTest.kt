package app.munin.recorder.service

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.recorder.A11yEventType
import app.munin.recorder.CaptureAppPolicy
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeField
import app.munin.recorder.SourceAppResolver
import app.munin.recorder.Surface
import app.munin.recorder.SurfaceClassifier
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CaptureEventGateTest {
    private val instagram = "com.instagram.android"
    private val youtube = "com.google.android.youtube"
    private val instagramOff = CaptureAppPolicy { it != SourceApp.INSTAGRAM_REELS }
    private val everythingOn = CaptureAppPolicy { true }

    @Test
    fun `an app the user switched off is never read`() {
        assertThat(CaptureEventGate.mayRead(SourceApp.INSTAGRAM_REELS, instagramOff)).isFalse()
    }

    @Test
    fun `an app the user left on is read`() {
        assertThat(CaptureEventGate.mayRead(SourceApp.YOUTUBE_SHORTS, instagramOff)).isTrue()
    }

    @Test
    fun `an app outside the allowlist is never read`() {
        assertThat(CaptureEventGate.mayRead(SourceApp.UNKNOWN, everythingOn)).isFalse()
    }

    @Test
    fun `a sample reel is never read by capture`() {
        assertThat(CaptureEventGate.mayRead(SourceApp.SAMPLE, everythingOn)).isFalse()
    }

    @Test
    fun `no package resolves to the sample source`() {
        val packages = listOf(instagram, youtube, "com.zhiliaoapp.musically", "app.munin", "")
        assertThat(packages.map { SourceAppResolver.fromPackage(it) }).doesNotContain(SourceApp.SAMPLE)
    }

    @Test
    fun `the active window of the sending app is walked`() {
        assertThat(CaptureEventGate.rootToWalk("root", instagram, instagram)).isEqualTo("root")
    }

    @Test
    fun `a window that belongs to another app is never walked`() {
        assertThat(CaptureEventGate.rootToWalk("root", youtube, instagram)).isNull()
        assertThat(CaptureEventGate.rootToWalk("root", "com.android.systemui", instagram)).isNull()
    }

    @Test
    fun `a window with no package is never walked`() {
        assertThat(CaptureEventGate.rootToWalk("root", null, instagram)).isNull()
    }

    @Test
    fun `no active window means no walk`() {
        assertThat(CaptureEventGate.rootToWalk<String>(null, instagram, instagram)).isNull()
    }

    /**
     * Why the event's own subtree is not an acceptable fallback: the player inside a DM, seen without
     * the thread around it, carries the ids of a real reel and none of the chat markers.
     */
    @Test
    fun `the player subtree of a reel shared in a DM would pass the gate on its own`() {
        val subtree =
            listOf(
                NodeField(
                    viewId = "$instagram:id/clips_author_username",
                    text = "friendone",
                    contentDesc = "friendone",
                ),
                NodeField(
                    viewId = "$instagram:id/clips_media_component",
                    text = null,
                    contentDesc = "Reel by friendone. Double tap to play or pause.",
                ),
            )
        val snapshot =
            CaptureSnapshot(
                sourceApp = SourceApp.INSTAGRAM_REELS,
                packageName = instagram,
                eventType = A11yEventType.WINDOW_CONTENT,
                fields = subtree,
                timestampMs = 1_000L,
                sessionId = SessionId.new(),
            )

        assertThat(SurfaceClassifier.classify(snapshot)).isEqualTo(Surface.REEL_PLAYER)
    }
}
