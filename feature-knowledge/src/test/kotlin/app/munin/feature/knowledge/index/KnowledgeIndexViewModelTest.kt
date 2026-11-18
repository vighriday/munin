package app.munin.feature.knowledge.index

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

/**
 * The Knowledge index ViewModel loads the distinct creator handles + topics for the top-level tab from
 * [KnowledgeRepository.observeCreators]/[observeTopics], and lists them in state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KnowledgeIndexViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // A SuggestionEngine over empty inputs → no suggestions (this test only asserts creators/topics).
    private fun suggestionEngine() =
        app.munin.vault.SuggestionEngine(
            watchSpans =
                object : app.munin.vault.WatchSpanRepository {
                    override suspend fun save(span: app.munin.core.model.WatchSpan) =
                        app.munin.core.common.AppResult.Success(Unit)

                    override suspend fun getById(
                        id: app.munin.core.model.WatchSpanId,
                    ): app.munin.core.model.WatchSpan? = null

                    override suspend fun forSession(sessionId: app.munin.core.model.SessionId) =
                        emptyList<app.munin.core.model.WatchSpan>()

                    override fun observeRecent(limit: Int) =
                        kotlinx.coroutines.flow.flowOf(
                            emptyList<app.munin.core.model.WatchSpan>(),
                        )

                    override suspend fun recentSnapshot(limit: Int) = emptyList<app.munin.core.model.WatchSpan>()

                    override suspend fun between(
                        fromMs: Long,
                        toMs: Long,
                        limit: Int,
                    ) = emptyList<app.munin.core.model.WatchSpan>()

                    override suspend fun topByAttention(limit: Int) = emptyList<String>()

                    override suspend fun linkToMemory(
                        spanId: app.munin.core.model.WatchSpanId,
                        memoryId: String,
                    ) = app.munin.core.common.AppResult.Success(
                        Unit,
                    )
                },
            revisitQueue =
                object : app.munin.vault.RevisitQueue {
                    override suspend fun candidates(limit: Int) = emptyList<app.munin.vault.RevisitItem>()

                    override suspend fun dismiss(id: app.munin.core.model.MemoryId) = Unit

                    override suspend fun markReviewed(id: app.munin.core.model.MemoryId) = Unit
                },
            dispatchers =
                object : app.munin.core.common.DispatcherProvider {
                    override val io = Dispatchers.Unconfined
                    override val default = Dispatchers.Unconfined
                    override val main = Dispatchers.Unconfined
                },
        )

    @Test
    fun `creators and topics are loaded into state`() =
        runTest {
            val vm =
                KnowledgeIndexViewModel(
                    FakeKnowledge(
                        creators = listOf("@chef", "@nonna"),
                        topics = listOf("pasta", "bread"),
                    ),
                    suggestionEngine(),
                )

            advanceUntilIdle()

            val state = vm.uiState.value
            assertThat(state.loading).isFalse()
            assertThat(state.creators).containsExactly("@chef", "@nonna").inOrder()
            assertThat(state.topics).containsExactly("pasta", "bread").inOrder()
        }
}
