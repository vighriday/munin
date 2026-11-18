package app.munin.observability

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The battery budget arithmetic: daily + hourly caps, 24h rolling window. Pure, no device. */
class PowerBudgetTest {
    private val hour = 60L * 60 * 1000
    private val day = 24 * hour

    @Test
    fun `fresh budget permits heavy work`() {
        val budget = PowerBudget()
        assertThat(budget.mayRunHeavyWork(day)).isTrue()
    }

    @Test
    fun `exceeding the hourly cap blocks heavy work`() {
        val budget = PowerBudget(hourlyCapPercent = 1.5)
        budget.recordDrain(day, 1.0)
        budget.recordDrain(day + 1, 1.0) // 2.0% in the same hour > 1.5 cap
        assertThat(budget.hourlyUsedPercent(day + 2)).isEqualTo(2.0)
        assertThat(budget.mayRunHeavyWork(day + 2)).isFalse()
    }

    @Test
    fun `exceeding the daily cap blocks heavy work even when the hour is clear`() {
        val budget = PowerBudget(dailyCapPercent = 6.0, hourlyCapPercent = 1.5)
        // Seven 1% drains spread across the day: under hourly, but 7% > 6% daily.
        for (i in 0 until 7) budget.recordDrain(i * 3 * hour, 1.0)
        val now = 7 * 3 * hour
        assertThat(budget.dailyUsedPercent(now)).isEqualTo(7.0)
        assertThat(budget.mayRunHeavyWork(now)).isFalse()
    }

    @Test
    fun `drains older than 24h fall out of the window`() {
        val budget = PowerBudget()
        budget.recordDrain(0, 5.0) // old
        budget.recordDrain(day + hour, 0.5) // recent, and record prunes the old one
        val now = day + hour
        assertThat(budget.dailyUsedPercent(now)).isEqualTo(0.5)
        assertThat(budget.mayRunHeavyWork(now)).isTrue()
    }
}
