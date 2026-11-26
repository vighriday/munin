package app.munin.feature.reflection

import app.munin.core.ai.inference.AiTasks
import app.munin.core.ai.inference.InferenceOutcome
import app.munin.core.ai.inference.InferenceRequest
import app.munin.core.ai.inference.InferenceRunner
import app.munin.core.ai.inference.PrivateText
import app.munin.core.ai.inference.QuizItem
import app.munin.core.common.MuninLogger
import app.munin.core.model.MemoryId
import app.munin.core.routing.AiEngine
import app.munin.core.routing.ReasonCode
import app.munin.vault.KnowledgeRepository
import app.munin.vault.QuizFact
import kotlinx.coroutines.CancellationException
import java.util.Locale
import javax.inject.Inject

/**
 * One multiple-choice quiz question. [correctIndex] ALWAYS points at the real extracted fact value;
 * [options] are the real value plus genuine sibling values (never fabricated). [sourceMemoryId] is the
 * receipt back to the reel the fact came from — every question links to its source. [phrasedBy] and
 * [phrasedByModel] name what wrote the question's wording, for its provenance chip.
 */
data class QuizQuestion(
    val prompt: String,
    val options: List<String>,
    val correctIndex: Int,
    val sourceMemoryId: MemoryId,
    val phrasedBy: AiEngine = AiEngine.RULES,
    val phrasedByModel: String? = null,
    val phrasingReasons: List<ReasonCode> = emptyList(),
)

/**
 * Generates the Recall Challenge (the review loop that *strengthens* memory). Active recall
 * over HIGH-confidence, sensitivity-gated extracted facts. The scientific defense of the whole product,
 * so its integrity is non-negotiable:
 *
 *  - Only [KnowledgeRepository.highConfidenceFacts] are eligible → never tests a low/unconfirmed claim.
 *  - The correct answer is ALWAYS the real fact value; distractors are ALWAYS real sibling values. The
 *    `QUIZ` task, which the router keeps on the device because a fact from the user's history is private,
 *    may only *word the question*. Its wording is used only when its own correct option is the real fact
 *    and the question doesn't give the answer away; otherwise the deterministic question stands. So a
 *    hallucinating or missing model can never make the quiz wrong; it only changes wording.
 */
class RecallChallenge
    @Inject
    constructor(
        private val knowledge: KnowledgeRepository,
        private val inference: InferenceRunner,
        private val logger: MuninLogger,
    ) {
        suspend fun generate(count: Int = DEFAULT_COUNT): List<QuizQuestion> {
            val facts = knowledge.highConfidenceFacts()
            // Only facts with at least one genuine distractor can be a fair multiple-choice question.
            val usable = facts.filter { it.siblingValues.isNotEmpty() }
            return usable.take(count).mapIndexed { index, fact -> toQuestion(fact, index) }
        }

        private suspend fun toQuestion(
            fact: QuizFact,
            index: Int,
        ): QuizQuestion {
            // Options = the real value + up to MAX_DISTRACTORS real siblings, arranged deterministically
            // (no Math.random — a stable rotation by the fact's index) so the answer isn't always slot 0.
            val distractors = fact.siblingValues.distinct().take(MAX_DISTRACTORS)
            val pool = (listOf(fact.value) + distractors)
            val rotation = index % pool.size
            val options = pool.drop(rotation) + pool.take(rotation)
            val correctIndex = options.indexOf(fact.value)
            val deterministic = QuizQuestion(deterministicPrompt(fact), options, correctIndex, fact.sourceMemoryId)
            return phrased(fact, deterministic)
        }

        /** The deterministic question, reworded by the model when its wording passes. Never the answer. */
        private suspend fun phrased(
            fact: QuizFact,
            deterministic: QuizQuestion,
        ): QuizQuestion {
            val request =
                InferenceRequest(
                    definition = AiTasks.quiz,
                    vars =
                        mapOf(
                            "source" to PrivateText.of("a ${fact.cardKind.lowercase(Locale.ROOT)} reel"),
                            "fact" to PrivateText.of("${fact.fieldKey}: ${fact.value}"),
                        ),
                    memoryId = fact.sourceMemoryId.value,
                    fallback = { QuizItem(deterministic.prompt, deterministic.options, deterministic.correctIndex) },
                )
            val outcome =
                try {
                    inference.run(request)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.w(TAG, "quiz wording degraded to the deterministic question: ${e.message}")
                    return deterministic
                }
            val item = (outcome as? InferenceOutcome.Model)?.value ?: return deterministic
            if (!item.isFaithfulTo(fact)) return deterministic
            val receipt = outcome.receipt
            return deterministic.copy(
                prompt = item.question.trim(),
                // An on-device answer whose engine went unreported is labelled without naming a model.
                phrasedBy = receipt.engine ?: AiEngine.GEMMA,
                phrasedByModel = receipt.modelId.takeIf { receipt.engine != null },
                phrasingReasons = receipt.reasons,
            )
        }

        /** The model's own correct option is the real fact, and its question doesn't contain the answer. */
        private fun QuizItem.isFaithfulTo(fact: QuizFact): Boolean {
            val answer = normalize(fact.value)
            val chosen = options.getOrNull(answerIndex)?.let(::normalize) ?: return false
            val question = normalize(question)
            return question.isNotEmpty() && answer.isNotEmpty() && answer !in question && chosen == answer
        }

        private fun deterministicPrompt(fact: QuizFact): String =
            "Which ${fact.fieldKey} did the ${fact.cardKind.lowercase(Locale.ROOT)} reel mention?"

        private fun normalize(text: String): String =
            text.lowercase(Locale.ROOT).replace(NOT_A_WORD, " ").trim().replace(SPACES, " ")

        private companion object {
            const val TAG = "RecallChallenge"
            const val DEFAULT_COUNT = 5
            const val MAX_DISTRACTORS = 3
            val NOT_A_WORD = Regex("[^\\p{L}\\p{M}\\p{N}]+")
            val SPACES = Regex(" +")
        }
    }
