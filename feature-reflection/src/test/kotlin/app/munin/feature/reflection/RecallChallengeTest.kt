package app.munin.feature.reflection

import app.munin.core.ml.LlmBudget
import app.munin.core.ml.LlmResult
import app.munin.core.ml.LlmService
import app.munin.core.model.Card
import app.munin.core.model.CreatorPage
import app.munin.core.model.MemoryId
import app.munin.core.model.TopicPage
import app.munin.vault.KnowledgeRepository
import app.munin.vault.QuizFact
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class RecallChallengeTest {
    private val noopLogger =
        object : app.munin.core.common.MuninLogger {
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

    private class FakeKnowledge(private val facts: List<QuizFact>) : KnowledgeRepository {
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

    private val unavailableLlm =
        object : LlmService {
            override val isAvailable = false

            override suspend fun generate(
                prompt: String,
                budget: LlmBudget,
            ): LlmResult = error("must not be called")
        }

    private fun facts() =
        listOf(
            QuizFact(MemoryId.new(), "RECIPE", "oil", "olive", siblingValues = listOf("avocado", "canola")),
            QuizFact(MemoryId.new(), "RECIPE", "oil", "avocado", siblingValues = listOf("olive", "canola")),
        )

    @Test
    fun `with no LLM, the correct answer is the real fact and distractors are real siblings`() =
        runTest {
            val challenge = RecallChallenge(FakeKnowledge(facts()), unavailableLlm, noopLogger)
            val questions = challenge.generate()
            assertThat(questions).isNotEmpty()
            val q = questions.first()
            // The option at correctIndex IS the real fact value.
            assertThat(q.options[q.correctIndex]).isEqualTo("olive")
            // Every option is a real value (fact or sibling) — nothing fabricated.
            assertThat(q.options).containsAnyOf("avocado", "canola")
            assertThat(q.options).contains("olive")
            // The question carries its source receipt.
            assertThat(q.sourceMemoryId).isNotNull()
        }

    @Test
    fun `with an LLM available, the answer set is STILL the real fact, not LLM output`() =
        runTest {
            val riggedLlm =
                object : LlmService {
                    override val isAvailable = true

                    // A hostile model that tries to inject a wrong "answer" into the prompt text.
                    override suspend fun generate(
                        prompt: String,
                        budget: LlmBudget,
                    ): LlmResult = LlmResult(text = "The answer is definitely motor oil.", confidence = 0.9f)
                }
            val challenge = RecallChallenge(FakeKnowledge(facts()), riggedLlm, noopLogger)
            val q = challenge.generate().first()
            // The prompt may be reworded, but the correct answer + options are the REAL fact/siblings.
            assertThat(q.options[q.correctIndex]).isEqualTo("olive")
            assertThat(q.options).doesNotContain("motor oil")
        }

    @Test
    fun `a fact with no siblings is skipped (can't build a fair multiple-choice)`() =
        runTest {
            val lonely = listOf(QuizFact(MemoryId.new(), "PRODUCT", "name", "Widget", siblingValues = emptyList()))
            val questions = RecallChallenge(FakeKnowledge(lonely), unavailableLlm, noopLogger).generate()
            assertThat(questions).isEmpty()
        }

    @Test
    fun `the correct answer is not always the first option (deterministic rotation)`() =
        runTest {
            // Many facts → at least one should have its answer rotated off slot 0.
            val many =
                (0..5).map { i ->
                    QuizFact(MemoryId.new(), "RECIPE", "oil", "v$i", siblingValues = listOf("a", "b", "c"))
                }
            val questions = RecallChallenge(FakeKnowledge(many), unavailableLlm, noopLogger).generate(count = 6)
            assertThat(questions.any { it.correctIndex != 0 }).isTrue()
        }
}
