package app.munin.recorder.projection.internal

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SecureSurfaceDetectorTest {
    @Test
    fun `all-black low-variance frame is flagged secure-or-blank`() {
        val black = IntArray(1024) { 0 }
        assertThat(SecureSurfaceDetector.isSecureOrBlank(black)).isTrue()
    }

    @Test
    fun `a normal frame with real luma variance is not flagged`() {
        val varied = IntArray(1024) { (it * 37) % 256 }
        assertThat(SecureSurfaceDetector.isSecureOrBlank(varied)).isFalse()
    }

    @Test
    fun `a near-black frame with tiny noise is still flagged`() {
        val nearBlack = IntArray(1024) { if (it % 100 == 0) 3 else 0 }
        assertThat(SecureSurfaceDetector.isSecureOrBlank(nearBlack)).isTrue()
    }

    @Test
    fun `an empty luma array is treated as unavailable (fail-closed)`() {
        assertThat(SecureSurfaceDetector.isSecureOrBlank(IntArray(0))).isTrue()
    }

    @Test
    fun `a black DRM frame with bright chrome overlay is still flagged`() {
        // Edge case: 1000 black cells + 24 bright cells → mean ~4.7 (near-black) but HIGH
        // variance. The old mean<6 AND variance<12 gate failed OPEN here, letting OCR/vision run on a
        // blanked DRM surface carrying a control bar / subtitle. Must now be flagged on the mean alone.
        val overlaid = IntArray(1024) { if (it < 24) 200 else 0 }
        assertThat(SecureSurfaceDetector.isSecureOrBlank(overlaid)).isTrue()
    }

    @Test
    fun `a genuinely bright content frame is NOT flagged even with some dark regions`() {
        // A real reel with a dark sky + bright subject: mean well above the black floor → capturable.
        val content = IntArray(1024) { if (it % 2 == 0) 150 else 40 }
        assertThat(SecureSurfaceDetector.isSecureOrBlank(content)).isFalse()
    }
}
