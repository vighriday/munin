package app.munin.feature.reflection.challenge

import app.munin.feature.reflection.QuizQuestion

/**
 * Recall Challenge state. [answers] maps a question index → the option index the user chose. [score]
 * is the running count correct. Empty when there isn't enough confirmed knowledge to build a quiz.
 */
data class ChallengeUiState(
    val loading: Boolean = true,
    val questions: List<QuizQuestion> = emptyList(),
    val currentIndex: Int = 0,
    val answers: Map<Int, Int> = emptyMap(),
    val score: Int = 0,
) {
    val isEmpty: Boolean get() = !loading && questions.isEmpty()
    val current: QuizQuestion? get() = questions.getOrNull(currentIndex)
    val answeredCurrent: Int? get() = answers[currentIndex]
    val finished: Boolean get() = questions.isNotEmpty() && answers.size == questions.size
}
