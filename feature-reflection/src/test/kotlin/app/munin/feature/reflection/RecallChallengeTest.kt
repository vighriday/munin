package app.munin.feature.reflection

import app.munin.core.ai.inference.QuizItem
import app.munin.core.model.Card
import app.munin.core.model.CreatorPage
import app.munin.core.model.MemoryId
import app.munin.core.model.TopicPage
import app.munin.core.routing.AiEngine
import app.munin.core.routing.AiTask
import app.munin.core.routing.DataOrigin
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

    private val unavailableLlm = FakeQuizRunner()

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
    fun `with no model the rules word the question and the chip says so`() =
        runTest {
            val q = RecallChallenge(FakeKnowledge(facts()), unavailableLlm, noopLogger).generate().first()
            assertThat(q.prompt).isEqualTo("Which oil did the recipe reel mention?")
            assertThat(q.phrasedBy).isEqualTo(AiEngine.RULES)
        }

    @Test
    fun `a faithful model wording is used, and the answer set is STILL the real fact`() =
        runTest {
            val model =
                FakeQuizRunner(
                    QuizItem("Which oil went into that dressing?", listOf("motor", "olive", "corn", "lard"), 1),
                )
            val q = RecallChallenge(FakeKnowledge(facts()), model, noopLogger).generate().first()
            assertThat(q.prompt).isEqualTo("Which oil went into that dressing?")
            assertThat(q.phrasedBy).isEqualTo(AiEngine.NANO)
            assertThat(q.phrasedByModel).isEqualTo("gemini-nano-test")
            // The model's own options never reach the quiz.
            assertThat(q.options[q.correctIndex]).isEqualTo("olive")
            assertThat(q.options).doesNotContain("motor")
        }

    @Test
    fun `a model whose correct option is not the real fact keeps the deterministic question`() =
        runTest {
            val rigged = FakeQuizRunner(QuizItem("Which oil was it?", listOf("motor", "olive", "corn", "lard"), 0))
            val q = RecallChallenge(FakeKnowledge(facts()), rigged, noopLogger).generate().first()
            assertThat(q.prompt).isEqualTo("Which oil did the recipe reel mention?")
            assertThat(q.phrasedBy).isEqualTo(AiEngine.RULES)
            assertThat(q.options[q.correctIndex]).isEqualTo("olive")
        }

    @Test
    fun `a model question that gives the answer away keeps the deterministic question`() =
        runTest {
            val leaky = FakeQuizRunner(QuizItem("Was it olive oil?", listOf("olive", "motor", "corn", "lard"), 0))
            val q = RecallChallenge(FakeKnowledge(facts()), leaky, noopLogger).generate().first()
            assertThat(q.prompt).isEqualTo("Which oil did the recipe reel mention?")
        }

    @Test
    fun `the fact is sent as private text, so the router keeps it on the device`() =
        runTest {
            val runner = FakeQuizRunner()
            RecallChallenge(FakeKnowledge(facts()), runner, noopLogger).generate()
            val request = runner.requests.first()
            assertThat(request.definition.task).isEqualTo(AiTask.QUIZ)
            assertThat(request.vars.values.map { it.origin }.toSet()).containsExactly(DataOrigin.USER_PRIVATE)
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
