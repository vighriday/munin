package app.munin.feature.reflection

import app.munin.core.common.MuninLogger
import app.munin.core.ml.LlmBudget
import app.munin.core.ml.LlmService
import app.munin.core.model.MemoryId
import app.munin.vault.KnowledgeRepository
import app.munin.vault.QuizFact
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

/**
 * One multiple-choice quiz question. [correctIndex] ALWAYS points at the real extracted fact value;
 * [options] are the real value plus genuine sibling values (never fabricated). [sourceMemoryId] is the
 * receipt back to the reel the fact came from — every question links to its source.
 */
data class QuizQuestion(
    val prompt: String,
    val options: List<String>,
    val correctIndex: Int,
    val sourceMemoryId: MemoryId,
)

/**
 * Generates the Recall Challenge (the review loop that *strengthens* memory). Active recall
 * over HIGH-confidence, sensitivity-gated extracted facts. The scientific defense of the whole product,
 * so its integrity is non-negotiable:
 *
 *  - Only [KnowledgeRepository.highConfidenceFacts] are eligible → never tests a low/unconfirmed claim.
 *  - The correct answer is ALWAYS the real fact value; distractors are ALWAYS real sibling values. The
 *    on-device LLM may *rephrase the prompt text* only — it is never trusted for the answer set. So a
 *    hallucinating or unavailable model can never make the quiz wrong; it only changes wording.
 */
class RecallChallenge
    @Inject
    constructor(
        private val knowledge: KnowledgeRepository,
        private val llm: LlmService,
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

            val prompt = phrasePrompt(fact)
            return QuizQuestion(
                prompt = prompt,
                options = options,
                correctIndex = correctIndex,
                sourceMemoryId = fact.sourceMemoryId,
            )
        }

        /** The deterministic prompt, optionally rephrased by the LLM. The ANSWER never depends on this. */
        private suspend fun phrasePrompt(fact: QuizFact): String {
            val deterministic = "Which ${fact.fieldKey} did the ${fact.cardKind.lowercase()} reel mention?"
            if (!llm.isAvailable) return deterministic
            return try {
                val result =
                    llm.generate(
                        "Rephrase this quiz question in one short sentence, keeping its meaning. " +
                            "Do NOT reveal or change the answer. Question: \"$deterministic\"",
                        LlmBudget(maxOutputTokens = 48, maxLatencyMs = 4_000),
                    )
                result.text.trim().ifBlank { deterministic }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logger.w(TAG, "quiz prompt rephrase degraded to deterministic: ${e.message}")
                deterministic
            }
        }

        private companion object {
            const val TAG = "RecallChallenge"
            const val DEFAULT_COUNT = 5
            const val MAX_DISTRACTORS = 3
        }
    }
