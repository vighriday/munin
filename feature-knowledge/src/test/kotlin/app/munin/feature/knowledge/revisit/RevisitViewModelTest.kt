package app.munin.feature.knowledge.revisit

import app.munin.core.model.MemoryId
import app.munin.vault.RevisitItem
import app.munin.vault.RevisitQueue
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RevisitViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private class FakeQueue(items: List<RevisitItem>) : RevisitQueue {
        private val remaining = items.toMutableList()
        val dismissed = mutableListOf<MemoryId>()

        override suspend fun candidates(limit: Int): List<RevisitItem> = remaining.toList()

        override suspend fun dismiss(id: MemoryId) {
            dismissed += id
            remaining.removeAll { it.memoryId == id }
        }

        override suspend fun markReviewed(id: MemoryId) {
            remaining.removeAll { it.memoryId == id }
        }
    }

    private fun item(id: String) = RevisitItem(MemoryId(id), "title-$id", "@c", "You rewatched this", 1_000)

    @Test
    fun `loads candidates then dismiss removes the item and persists`() =
        runTest {
            val m1 = item("m1")
            val queue = FakeQueue(listOf(m1, item("m2")))
            val vm = RevisitViewModel(queue)
            advanceUntilIdle()
            assertThat(vm.uiState.value.items).hasSize(2)

            vm.dismiss(MemoryId("m1"))
            advanceUntilIdle()
            assertThat(vm.uiState.value.items.map { it.memoryId.value }).containsExactly("m2")
            assertThat(queue.dismissed).contains(MemoryId("m1"))
        }

    @Test
    fun `empty queue yields an empty state`() =
        runTest {
            val vm = RevisitViewModel(FakeQueue(emptyList()))
            advanceUntilIdle()
            assertThat(vm.uiState.value.isEmpty).isTrue()
        }
}
