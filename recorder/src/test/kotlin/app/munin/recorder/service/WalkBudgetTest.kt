package app.munin.recorder.service

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WalkBudgetTest {
    @Test
    fun `a walk within both limits is whole`() {
        val budget = WalkBudget(maxVisits = 3, maxRecorded = 2)
        repeat(3) { assertThat(budget.visit()).isTrue() }
        assertThat(budget.mayRecord(1)).isTrue()
        assertThat(budget.cutShort).isFalse()
    }

    @Test
    fun `running out of visits cuts the walk short`() {
        val budget = WalkBudget(maxVisits = 2, maxRecorded = 10)
        budget.visit()
        budget.visit()
        assertThat(budget.visit()).isFalse()
        assertThat(budget.cutShort).isTrue()
    }

    @Test
    fun `running out of room to record cuts the walk short`() {
        val budget = WalkBudget(maxVisits = 100, maxRecorded = 2)
        assertThat(budget.mayRecord(2)).isFalse()
        assertThat(budget.cutShort).isTrue()
    }
}
