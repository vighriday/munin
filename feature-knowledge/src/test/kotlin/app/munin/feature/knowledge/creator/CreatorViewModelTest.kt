package app.munin.feature.knowledge.creator

import androidx.lifecycle.SavedStateHandle
import app.munin.core.model.CreatorId
import app.munin.core.model.CreatorPage
import app.munin.core.model.CreatorRef
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.SourceApp
import app.munin.feature.knowledge.card.FakeKnowledge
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
import java.time.Instant

/**
 * The Creator ViewModel loads a creator's aggregated page from [KnowledgeRepository.creatorPage] using
 * the `handle` nav arg, and exposes it (memories + count + topics) in state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CreatorViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `the creator page is loaded into state with its memories`() =
        runTest {
            val page =
                CreatorPage(
                    handle = "@chef",
                    displayName = "Chef Bob",
                    memoryCount = 2,
                    memories = listOf(memory("m1"), memory("m2")),
                    topics = listOf("pasta", "bread"),
                )
            val vm = CreatorViewModel(FakeKnowledge(creator = page), savedState("@chef"))

            advanceUntilIdle()

            val state = vm.uiState.value
            assertThat(state.loading).isFalse()
            assertThat(state.page).isEqualTo(page)
            assertThat(state.page?.memories).hasSize(2)
        }

    private fun savedState(handle: String) = SavedStateHandle(mapOf("handle" to handle))

    private fun memory(id: String) =
        MemoryObject(
            id = MemoryId(id),
            sourceApp = SourceApp.INSTAGRAM_REELS,
            capturedAt = Instant.ofEpochMilli(0),
            creator = CreatorRef(CreatorId.new(), "@chef"),
        )
}
