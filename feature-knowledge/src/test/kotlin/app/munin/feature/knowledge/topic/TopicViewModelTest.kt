package app.munin.feature.knowledge.topic

import androidx.lifecycle.SavedStateHandle
import app.munin.core.model.CreatorId
import app.munin.core.model.CreatorRef
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.SourceApp
import app.munin.core.model.TopicPage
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
 * The Topic ViewModel loads a topic hub from [KnowledgeRepository.topicPage] using the `topic` nav
 * arg, and exposes it (memories + count + creators + digest) in state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TopicViewModelTest {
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
    fun `the topic page is loaded into state with its memories and creators`() =
        runTest {
            val page =
                TopicPage(
                    topic = "pasta",
                    memoryCount = 2,
                    memories = listOf(memory("m1"), memory("m2")),
                    creators = listOf("@chef", "@nonna"),
                    digest = emptyList(),
                )
            val vm = TopicViewModel(FakeKnowledge(topic = page), savedState("pasta"))

            advanceUntilIdle()

            val state = vm.uiState.value
            assertThat(state.loading).isFalse()
            assertThat(state.page).isEqualTo(page)
            assertThat(state.page?.creators).containsExactly("@chef", "@nonna")
        }

    private fun savedState(topic: String) = SavedStateHandle(mapOf("topic" to topic))

    private fun memory(id: String) =
        MemoryObject(
            id = MemoryId(id),
            sourceApp = SourceApp.INSTAGRAM_REELS,
            capturedAt = Instant.ofEpochMilli(0),
            creator = CreatorRef(CreatorId.new(), "@chef"),
        )
}
