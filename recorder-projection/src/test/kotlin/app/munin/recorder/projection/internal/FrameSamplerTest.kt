package app.munin.recorder.projection.internal

import app.munin.core.common.MuninClock
import app.munin.observability.PowerBudget
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant

class FrameSamplerTest {
    private fun clockAt(ms: Long) =
        object : MuninClock {
            override fun now(): Instant = Instant.ofEpochMilli(ms)
        }

    @Test
    fun `sampling is refused once the hourly cap is exceeded`() {
        val budget = PowerBudget(hourlyCapPercent = 1.5)
        budget.recordDrain(1_000, 2.0, 1_000) // blow the 1.5%/hr cap
        val sampler = FrameSampler(budget, clockAt(1_000))
        assertThat(sampler.shouldSampleNow()).isFalse()
    }

    @Test
    fun `sampling is allowed under budget`() {
        val sampler = FrameSampler(PowerBudget(), clockAt(1_000))
        assertThat(sampler.shouldSampleNow()).isTrue()
    }

    @Test
    fun `cadence backs off as the hourly budget fills`() {
        val budget = PowerBudget()
        val atRest = FrameSampler(budget, clockAt(1_000)).nextDelayMs()
        budget.recordDrain(1_000, 1.2, 1_000) // near the 1.5%/hr cap
        val underPressure = FrameSampler(budget, clockAt(1_000)).nextDelayMs()
        assertThat(underPressure).isGreaterThan(atRest)
    }
}
