package app.munin.core.ml.internal

import app.munin.core.ml.LlmBudget
import app.munin.core.ml.LlmResult
import app.munin.core.ml.LlmService

/**
 * The fallback rung of the LLM ladder: a deterministic, extractive summarizer
 * that runs with NO model, so the Tier-2 pipeline has a real, non-crashing engine before Gemma 4 on
 * LiteRT-LM is provisioned on-device. It never fabricates — it selects and compresses the strongest
 * sentence(s) from the provided evidence, which is the honest floor for "summarize this text".
 *
 * When the real Gemma engine lands it is bound over this via the ladder; this class stays as the
 * guaranteed fallback (and the engine used on an emulator / a device where the model isn't present).
 * DEVICE-PROOF-PENDING: the generative Gemma path is not runtime-proven until the model is on a phone;
 * this deterministic path IS proven (pure, unit-tested).
 */
class DeterministicLlmService : LlmService {
    // Always available — it needs no model. The generative engine flips this true when it loads.
    override val isAvailable: Boolean = true

    override suspend fun generate(
        prompt: String,
        budget: LlmBudget,
    ): LlmResult {
        val evidence = prompt.substringAfter(EVIDENCE_MARKER, prompt).trim()
        if (evidence.isBlank()) {
            return LlmResult(text = "", confidence = 0f)
        }
        val summary = extractiveSummary(evidence, budget.maxOutputTokens)
        // Confidence is modest + honest: this is extractive, not an understanding model.
        return LlmResult(text = summary, confidence = FALLBACK_CONFIDENCE, truncated = summary.length < evidence.length)
    }

    /** Pick the most informative sentence(s) up to a rough token budget. No new words are invented. */
    private fun extractiveSummary(
        text: String,
        maxTokens: Int,
    ): String {
        val sentences =
            text.split(Regex("(?<=[.!?])\\s+"))
                .map { it.trim() }
                .filter { it.isNotBlank() }
        if (sentences.isEmpty()) return text.take(maxTokens * APPROX_CHARS_PER_TOKEN)

        // Rank by length as a crude information proxy (longer = more content); take the best that fit.
        val budgetChars = maxTokens * APPROX_CHARS_PER_TOKEN
        val ranked = sentences.sortedByDescending { it.length }
        val chosen = mutableListOf<String>()
        var used = 0
        for (s in ranked) {
            if (used + s.length > budgetChars && chosen.isNotEmpty()) break
            chosen += s
            used += s.length
        }
        // Restore original order among the chosen for readability.
        return sentences.filter { it in chosen }.joinToString(" ")
    }

    private companion object {
        const val EVIDENCE_MARKER = "EVIDENCE:"
        const val FALLBACK_CONFIDENCE = 0.5f
        const val APPROX_CHARS_PER_TOKEN = 4
    }
}
