package app.munin.feature.reflection.challenge

import app.munin.core.common.MuninLogger
import app.munin.core.ml.LlmBudget
import app.munin.core.ml.LlmResult
import app.munin.core.ml.LlmService
import app.munin.core.model.Card
import app.munin.core.model.CreatorPage
import app.munin.core.model.MemoryId
import app.munin.core.model.TopicPage
import app.munin.feature.reflection.RecallChallenge
import app.munin.vault.KnowledgeRepository
import app.munin.vault.QuizFact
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
class ChallengeViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private val noopLogger =
        object : MuninLogger {
            override fun d(
                tag: String,
                message: String,
            ) {}

            override fun i(
                tag: String,
                message: String,
            ) {}

            override fun w(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) {}

            override fun e(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) {}
        }

    private val unavailableLlm =
        object : LlmService {
            override val isAvailable = false

            override suspend fun generate(
                prompt: String,
                budget: LlmBudget,
            ): LlmResult = error("unused")
        }

    private fun knowledge(facts: List<QuizFact>) =
        object : KnowledgeRepository {
            override suspend fun card(memoryId: MemoryId): Card? = null

            override suspend fun redactField(
                memoryId: MemoryId,
                fieldKey: String,
                valueText: String,
            ) = Unit

            override suspend fun restoreRedactedFields(memoryId: MemoryId) = Unit

            override suspend fun redactedFieldCount(memoryId: MemoryId): Int = 0

            override suspend fun creatorPage(handle: String): CreatorPage =
                CreatorPage(
                    handle,
                    null,
                    0,
                    emptyList(),
                    emptyList(),
                )

            override suspend fun topicPage(topic: String): TopicPage =
                TopicPage(
                    topic,
                    0,
                    emptyList(),
                    emptyList(),
                    emptyList(),
                )

            override suspend fun observeCreators(limit: Int): List<String> = emptyList()

            override suspend fun observeTopics(limit: Int): List<String> = emptyList()

            override suspend fun highConfidenceFacts(limit: Int): List<QuizFact> = facts

            override suspend fun recentCards(limit: Int): List<Card> = emptyList()
        }

    private fun vm(facts: List<QuizFact>) =
        ChallengeViewModel(RecallChallenge(knowledge(facts), unavailableLlm, noopLogger))

    @Test
    fun `loads questions then scores a correct answer and advances`() =
        runTest {
            val facts =
                listOf(
                    QuizFact(MemoryId.new(), "RECIPE", "oil", "olive", listOf("avocado")),
                    QuizFact(MemoryId.new(), "RECIPE", "oil", "avocado", listOf("olive")),
                )
            val viewModel = vm(facts)
            advanceUntilIdle()
            val loaded = viewModel.uiState.value
            assertThat(loaded.loading).isFalse()
            assertThat(loaded.questions).isNotEmpty()

            // Answer the current question correctly → score increments.
            val correct = loaded.current!!.correctIndex
            viewModel.onAnswer(correct)
            assertThat(viewModel.uiState.value.score).isEqualTo(1)
            assertThat(viewModel.uiState.value.answeredCurrent).isEqualTo(correct)
        }

    @Test
    fun `empty fact pool yields an empty quiz state`() =
        runTest {
            val viewModel = vm(emptyList())
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.isEmpty).isTrue()
        }
}
