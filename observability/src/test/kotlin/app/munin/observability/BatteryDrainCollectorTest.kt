package app.munin.observability

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The battery-delta → [PowerBudget] feed: only a level DROP is a drain; a rise (charging) or a steady
 * reading records nothing; the first sample only seeds state. Pure, no device.
 */
class BatteryDrainCollectorTest {
    @Test
    fun `a battery level DROP records a positive drain`() {
        val budget = PowerBudget()
        val collector = BatteryDrainCollector(budget)
        collector.onBatteryLevel(80, 1000)
        collector.onBatteryLevel(79, 2000)
        assertThat(budget.hourlyUsedPercent(2000)).isEqualTo(1.0)
    }

    @Test
    fun `a battery level RISE (charging) records nothing`() {
        val budget = PowerBudget()
        val collector = BatteryDrainCollector(budget)
        collector.onBatteryLevel(50, 1000)
        collector.onBatteryLevel(55, 2000)
        assertThat(budget.hourlyUsedPercent(2000)).isEqualTo(0.0)
    }

    @Test
    fun `the first sample only seeds state and records nothing`() {
        val budget = PowerBudget()
        val collector = BatteryDrainCollector(budget)
        collector.onBatteryLevel(80, 1000)
        assertThat(budget.hourlyUsedPercent(1000)).isEqualTo(0.0)
    }
}
