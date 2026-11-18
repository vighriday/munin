package app.munin.core.ml

import app.munin.core.model.RunnerTier

/** The honest model id for the deterministic (no-model) extractive rung. */
const val DETERMINISTIC_LLM_MODEL_ID = "deterministic-extractive@1"

/**
 * Background on-device LLM capability used by the Extractor for summarization and
 * source-grounded typed extraction.
 *
 * Engine (hard rule): **Gemma 4 (E2B/E4B) on LiteRT-LM on every device** — the deterministic
 * extractive rung as the guaranteed fallback. Gemini Nano / ML Kit GenAI are AICore-backed and
 * FOREGROUND-ONLY (`BACKGROUND_USE_BLOCKED`), so they are NEVER used here; they are reserved for
 * the interactive in-app path.
 *
 * Implementations: [app.munin.core.ml.internal.GemmaLlmService] (generative, MediaPipe LLM
 * Inference / LiteRT — model-load device-gated), [app.munin.core.ml.internal.DeterministicLlmService]
 * (extractive fallback, always available), composed by [app.munin.core.ml.internal.LadderLlmService].
 */
interface LlmService : MemoryReleasable {
    /** Whether an engine is loaded/available on this device+tier right now. */
    val isAvailable: Boolean

    /** Grounded free-text generation. Prompts must instruct "use ONLY provided evidence". */
    suspend fun generate(
        prompt: String,
        budget: LlmBudget = LlmBudget(),
    ): LlmResult
}

data class LlmBudget(
    val maxOutputTokens: Int = 256,
    val maxLatencyMs: Long = 8_000,
)

data class LlmResult(
    val text: String,
    val confidence: Float,
    val truncated: Boolean = false,
    // Which rung ACTUALLY produced this text, threaded into provenance so it never over-claims
    // The deterministic fallback is ON_DEVICE_LOW; the generative Gemma rung stamps
    // ON_DEVICE_HIGH. Defaults are the honest floor — a result is never mislabeled high-tier by omission.
    val runnerTier: RunnerTier = RunnerTier.ON_DEVICE_LOW,
    val modelId: String = DETERMINISTIC_LLM_MODEL_ID,
)
