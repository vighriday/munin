package app.munin.core.ml.internal

import app.munin.core.common.MuninLogger
import app.munin.core.ml.LlmBudget
import app.munin.core.ml.LlmResult
import app.munin.core.ml.LlmService

/**
 * The LLM ladder itself, as a single [LlmService] the pipeline programs against.
 * It tries the **generative** rung ([primary], real Gemma on LiteRT-LM) first and **falls to the
 * deterministic extractive rung** ([fallback]) whenever the generative engine is unavailable or
 * returns nothing usable. Callers (e.g. `Tier2Upgrader`) issue one `generate` call and get the best
 * rung that can answer — no branching in the caller, no code change when the model is provisioned.
 *
 * `isAvailable` is always true: the deterministic rung needs no model, so the ladder can ALWAYS
 * produce a grounded summary. The value the generative rung adds is quality, not availability.
 *
 * Fail-safe: any throw from the generative rung is caught and demoted to a fallback — a broken or
 * half-loaded model must never crash the Tier-2 worker or block the queue.
 */
class LadderLlmService(
    private val primary: LlmService,
    private val fallback: LlmService,
    private val logger: MuninLogger,
) : LlmService {
    // The floor rung (deterministic) is always available, so the ladder always is.
    override val isAvailable: Boolean = true

    override suspend fun generate(
        prompt: String,
        budget: LlmBudget,
    ): LlmResult {
        if (primary.isAvailable) {
            val generative =
                try {
                    primary.generate(prompt, budget)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // Throwable, not Exception: an OutOfMemoryError from the generative
                    // rung on a low-RAM device is an Error, not an Exception — it must demote to the
                    // deterministic rung, not crash the Tier-2 worker.
                    logger.w(TAG, "generative rung threw → deterministic fallback: ${e.message}")
                    null
                }
            if (generative != null && generative.text.isNotBlank()) {
                return generative
            }
            logger.i(TAG, "generative rung produced nothing usable → deterministic fallback")
        }
        return fallback.generate(prompt, budget)
    }

    /** Fan memory-pressure release out to both rungs. */
    override fun releaseNativeMemory() {
        primary.releaseNativeMemory()
        fallback.releaseNativeMemory()
    }

    private companion object {
        const val TAG = "LlmLadder"
    }
}
