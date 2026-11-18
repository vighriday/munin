package app.munin.core.ml.internal

import app.munin.core.ml.EmbeddingModel
import app.munin.core.ml.LlmBudget
import app.munin.core.ml.LlmResult
import app.munin.core.ml.LlmService
import app.munin.core.ml.ModelUnavailableException

/*
 * The honest LOW-tier engines. A device the classifier put in DeviceTier.LOW deliberately runs NO
 * generative model and NO learned embedder — not "the model hasn't downloaded yet" but "we never run
 * one here" (DeviceTier KDoc: a 7B-class model thermally throttles to uselessness on such a SoC). These
 * make that decision explicit at the DI seam so the LOW device gets the deterministic rung immediately,
 * without probing app-private storage for a file that will never be provisioned for it.
 *
 * Public (referenced from the `:vault`/`:extractor` DI providers) though they live in the `.internal`
 * package alongside the real engines they stand in for.
 */

/**
 * LOW-tier generative rung: permanently unavailable, so [app.munin.core.ml.internal.LadderLlmService]
 * routes straight to the deterministic extractive rung. [generate] still returns an empty
 * zero-confidence result (never throws) in case it is ever called directly.
 */
object UnavailableLlmService : LlmService {
    override val isAvailable: Boolean = false

    override suspend fun generate(
        prompt: String,
        budget: LlmBudget,
    ): LlmResult = LlmResult(text = "", confidence = 0f)
}

/**
 * LOW-tier embedder: every [embed] raises [ModelUnavailableException], so
 * [app.munin.vault.internal.GemmaEmbedder] falls to its deterministic bag-of-words rung. [dimension]
 * matches EmbeddingGemma's 768 so nothing downstream branches on the value.
 */
object UnavailableEmbeddingModel : EmbeddingModel {
    override val dimension: Int = 768

    override suspend fun embed(text: String): FloatArray =
        throw ModelUnavailableException("LOW tier runs no on-device embedder — deterministic fallback only")
}
