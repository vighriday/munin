package app.munin.recorder.service

import app.munin.recorder.A11yEventType
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HarvestThrottleTest {
    private val throttle = HarvestThrottle(windowMs = 300)

    @Test
    fun `a burst of content changes is read now and once more after it settles`() {
        assertThat(throttle.admit(A11yEventType.WINDOW_CONTENT, 1_000)).isTrue()
        assertThat(throttle.admit(A11yEventType.WINDOW_CONTENT, 1_100)).isFalse()
        assertThat(throttle.admit(A11yEventType.WINDOW_CONTENT, 1_200)).isFalse()

        assertThat(throttle.trailingDueMs).isEqualTo(1_500)
        assertThat(throttle.trailingFired(1_400)).isFalse()
        assertThat(throttle.trailingFired(1_500)).isTrue()
        assertThat(throttle.trailingFired(1_800)).isFalse()
    }

    @Test
    fun `a harvest inside the wait makes the trailing one unnecessary`() {
        throttle.admit(A11yEventType.WINDOW_CONTENT, 1_000)
        throttle.admit(A11yEventType.WINDOW_CONTENT, 1_100)

        assertThat(throttle.admit(A11yEventType.WINDOW_CONTENT, 1_300)).isTrue()
        assertThat(throttle.trailingDueMs).isNull()
        assertThat(throttle.trailingFired(1_400)).isFalse()
    }

    @Test
    fun `scrolls and window changes are always read`() {
        throttle.admit(A11yEventType.WINDOW_CONTENT, 1_000)

        assertThat(throttle.admit(A11yEventType.SCROLLED, 1_010)).isTrue()
        assertThat(throttle.admit(A11yEventType.WINDOW_STATE, 1_020)).isTrue()
        assertThat(throttle.trailingDueMs).isNull()
    }
}
