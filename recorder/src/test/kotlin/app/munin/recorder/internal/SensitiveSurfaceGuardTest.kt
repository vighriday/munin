package app.munin.recorder.internal

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.recorder.A11yEventType
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeField
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SensitiveSurfaceGuardTest {
    private fun snap(fields: List<NodeField>) =
        CaptureSnapshot(
            sourceApp = SourceApp.INSTAGRAM_REELS,
            packageName = "com.instagram.android",
            eventType = A11yEventType.WINDOW_CONTENT,
            fields = fields,
            timestampMs = 0,
            sessionId = SessionId.new(),
        )

    @Test
    fun `a password field is sensitive`() {
        val f =
            listOf(
                NodeField(viewId = null, text = null, contentDesc = "Password", className = "android.widget.EditText"),
            )
        assertThat(SensitiveSurfaceGuard.isSensitive(snap(f))).isTrue()
    }

    @Test
    fun `a DM compose field is sensitive`() {
        val f = listOf(NodeField(viewId = null, text = "Message…", contentDesc = null))
        assertThat(SensitiveSurfaceGuard.isSensitive(snap(f))).isTrue()
    }

    @Test
    fun `an OTP prompt is sensitive`() {
        val f = listOf(NodeField(viewId = null, text = "Enter OTP sent to your phone", contentDesc = null))
        assertThat(SensitiveSurfaceGuard.isSensitive(snap(f))).isTrue()
    }

    @Test
    fun `a normal reel is not sensitive`() {
        val f =
            listOf(
                NodeField(viewId = "com.instagram.android:id/clips_author_username", text = "sample.creator"),
                NodeField(viewId = null, text = null, contentDesc = "SAMPLE 2.0 MAX FREE"),
            )
        assertThat(SensitiveSurfaceGuard.isSensitive(snap(f))).isFalse()
    }
}
