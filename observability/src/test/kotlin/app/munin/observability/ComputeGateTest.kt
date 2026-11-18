package app.munin.observability

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ComputeGateTest {
    private val now = 1_723_600_000_000L

    private fun gate(
        budget: PowerBudget = PowerBudget(),
        throttling: Boolean = false,
    ) = ComputeGate(budget, { throttling })

    @Test
    fun `allows work on a cool device with budget headroom`() {
        assertThat(gate().evaluate(now)).isEqualTo(ComputeVerdict.ALLOWED)
    }

    @Test
    fun `defers while thermally throttled`() {
        assertThat(gate(throttling = true).evaluate(now)).isEqualTo(ComputeVerdict.DEFERRED_THERMAL)
    }

    @Test
    fun `defers once the battery budget is spent`() {
        val spent = PowerBudget(hourlyCapPercent = 1.0)
        spent.recordDrain(now, 2.0, now)
        assertThat(gate(budget = spent).evaluate(now)).isEqualTo(ComputeVerdict.DEFERRED_BATTERY_BUDGET)
    }

    @Test
    fun `thermal wins over budget when both would defer`() {
        // Heat is the acute problem and the more useful thing to report, so it is checked first.
        val spent = PowerBudget(hourlyCapPercent = 1.0)
        spent.recordDrain(now, 2.0, now)
        assertThat(gate(budget = spent, throttling = true).evaluate(now))
            .isEqualTo(ComputeVerdict.DEFERRED_THERMAL)
    }

    @Test
    fun `a throwing thermal reader does not block work forever`() {
        // A device whose thermal API misbehaves must still do its work, not defer indefinitely.
        val exploding = ThermalStatusReader { error("no thermal API on this device") }
        assertThat(ComputeGate(PowerBudget(), exploding).mayRun(now)).isTrue()
    }

    @Test
    fun `budget pressure clears once the hour rolls forward`() {
        val budget = PowerBudget(hourlyCapPercent = 1.0)
        budget.recordDrain(now, 2.0, now)
        val gate = gate(budget = budget)

        assertThat(gate.mayRun(now)).isFalse()
        // Deferral is temporary by construction — the caller retries and eventually proceeds.
        assertThat(gate.mayRun(now + 61 * 60 * 1000L)).isTrue()
    }
}
