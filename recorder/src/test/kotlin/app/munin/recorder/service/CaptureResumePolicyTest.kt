package app.munin.recorder.service

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CaptureResumePolicyTest {
    @Test
    fun `capture the user left on comes back when its notification can show`() {
        assertThat(CaptureResumePolicy.decide(wanted = true, indicatorVisible = true))
            .isEqualTo(CaptureResume.RESUME)
    }

    @Test
    fun `capture never resumes without a visible notification`() {
        assertThat(CaptureResumePolicy.decide(wanted = true, indicatorVisible = false))
            .isEqualTo(CaptureResume.HOLD_WITHOUT_INDICATOR)
    }

    @Test
    fun `capture the user left off stays off`() {
        assertThat(CaptureResumePolicy.decide(wanted = false, indicatorVisible = true))
            .isEqualTo(CaptureResume.STAY_OFF)
        assertThat(CaptureResumePolicy.decide(wanted = false, indicatorVisible = false))
            .isEqualTo(CaptureResume.STAY_OFF)
    }
}
