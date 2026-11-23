package app.munin.core.ai.inference

import app.munin.core.model.CardKind
import app.munin.core.model.SensitivityCategory
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TaskRulesTest {
    private val card =
        CardDraft(
            kind = CardKind.RECIPE,
            title = "Dal tadka",
            ingredients = listOf("1 cup dal"),
            steps = listOf("Boil"),
            items = emptyList(),
            places = emptyList(),
            confidence = 0.8,
        )
    private val quiz = QuizItem("Which spice?", listOf("cumin", "mustard", "salt", "sugar"), 0)

    private fun <T> TaskCheck<T>.problem(): String? = (this as? TaskCheck.Invalid)?.problem

    private fun <T> TaskCheck<T>.value(): T? = (this as? TaskCheck.Valid)?.value

    @Test
    fun `a card needs a title and a confidence from 0 to 1`() {
        assertThat(TaskRules.cardDraft(card).value()).isEqualTo(card)
        assertThat(TaskRules.cardDraft(card.copy(title = "  ")).problem()).contains("title")
        assertThat(TaskRules.cardDraft(card.copy(confidence = 1.2)).problem()).contains("confidence")
        assertThat(TaskRules.cardDraft(card.copy(confidence = -0.1)).problem()).contains("confidence")
        assertThat(TaskRules.cardDraft(card.copy(confidence = Double.NaN)).problem()).contains("confidence")
    }

    @Test
    fun `a summary is trimmed, with at most four clean topics`() {
        val cleaned =
            TaskRules
                .reelSummary(ReelSummary("  A dal. ", listOf(" Cooking ", "", "DAL", "lentils", "spice", "extra")))
                .value()

        assertThat(cleaned?.summary).isEqualTo("A dal.")
        assertThat(cleaned?.topics).containsExactly("cooking", "dal", "lentils", "spice").inOrder()
    }

    @Test
    fun `an empty summary is a problem`() {
        assertThat(TaskRules.reelSummary(ReelSummary(" ", emptyList())).problem()).contains("summary")
    }

    @Test
    fun `a translation needs english text`() {
        assertThat(TaskRules.translation(Translation("hi", " ", null)).problem()).contains("englishText")
        assertThat(TaskRules.translation(Translation("hi", "Dal", null)).value()).isNotNull()
    }

    @Test
    fun `a verdict needs a confidence from 0 to 1`() {
        val verdict = SensitivityVerdict(SensitivityCategory.NONE, 0.5)

        assertThat(TaskRules.verdict(verdict).value()).isEqualTo(verdict)
        assertThat(TaskRules.verdict(verdict.copy(confidence = 2.0)).problem()).contains("confidence")
    }

    @Test
    fun `a quiz needs four different options and a real answer`() {
        assertThat(TaskRules.quiz(quiz).value()).isEqualTo(quiz)
        assertThat(TaskRules.quiz(quiz.copy(question = "")).problem()).contains("question")
        assertThat(TaskRules.quiz(quiz.copy(options = listOf("a", "b", "c"))).problem()).contains("exactly 4")
        assertThat(TaskRules.quiz(quiz.copy(options = listOf("a", "A ", "c", "d"))).problem()).contains("different")
        assertThat(TaskRules.quiz(quiz.copy(options = listOf("a", "", "c", "d"))).problem()).contains("non-empty")
        assertThat(TaskRules.quiz(quiz.copy(answerIndex = 4)).problem()).contains("answerIndex")
        assertThat(TaskRules.quiz(quiz.copy(answerIndex = -1)).problem()).contains("answerIndex")
    }

    @Test
    fun `a digest keeps its real points and needs at least one`() {
        val point = TopicPoint("Dal needs cumin", listOf("m1"))

        assertThat(TaskRules.topicDigest(TopicDigest(listOf(point, TopicPoint(" ", emptyList())))).value()?.points)
            .containsExactly(point)
        assertThat(TaskRules.topicDigest(TopicDigest(emptyList())).problem()).contains("points")
    }

    @Test
    fun `a missing object or blank text is invalid`() {
        assertThat(AiTasks.reelSummary.check(null).problem()).contains("JSON")
        assertThat(AiTasks.answer.check(null).problem()).contains("empty")
        assertThat(AiTasks.answer.check("  ").problem()).contains("empty")
        assertThat(AiTasks.answer.check(" From [1]. ").value()).isEqualTo("From [1].")
    }
}
