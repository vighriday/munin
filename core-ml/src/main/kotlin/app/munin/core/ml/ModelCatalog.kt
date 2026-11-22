package app.munin.core.ml

import app.munin.core.model.DeviceTier

/**
 * A concrete on-device model artifact: the file to load ([fileName], resolved under `filesDir/models/`
 * by the engine) and the honest provenance id ([modelId]) stamped on every output it produces, so a
 * MID device's summary is never mislabeled as the HIGH model's.
 */
data class ModelSpec(
    val fileName: String,
    val modelId: String,
)

/**
 * The tier→model map: given a device's [DeviceTier], which concrete model variant runs — or
 * `null` when that tier deliberately runs NO such model and the deterministic rung answers instead.
 *
 * This is the bridge between tiering and loading: the tier decision now actually selects the
 * artifact that loads, instead of every device blindly probing for one hardcoded file. Fail-safe — a
 * tier only ever maps to a model light enough to run on it (see [DeviceTier] KDoc; LOW runs none).
 *
 * The filenames name artifacts a later provisioning brick places on-device (Hybrid delivery: a small
 * bundled model + an optional pinned download). Until an artifact is present the engine reports
 * unavailable and the deterministic rung answers — no crash, honest degrade.
 */
object ModelCatalog {
    /** Gemma 4 E2B in LiteRT-LM format, the model for mid-range phones. */
    val GEMMA_4_E2B = ModelSpec("gemma-4-E2B-it.litertlm", "gemma-4-e2b-litertlm")

    /** Gemma 4 E4B in LiteRT-LM format, the model for high-end phones. */
    val GEMMA_4_E4B = ModelSpec("gemma-4-E4B-it.litertlm", "gemma-4-e4b-litertlm")

    /**
     * The generative model for a tier, or `null` for [DeviceTier.LOW], which runs NO generative model:
     * a model this size thermally throttles to uselessness on such a SoC, so the deterministic rung
     * answers there rather than pretending to run one.
     */
    fun generativeLlm(tier: DeviceTier): ModelSpec? =
        when (tier) {
            DeviceTier.LOW -> null
            DeviceTier.MID -> GEMMA_4_E2B
            DeviceTier.HIGH -> GEMMA_4_E4B
        }

    /**
     * The older MediaPipe `.task` Gemma for a tier. Munin no longer offers it for install, but a copy the
     * user already handed over keeps working when no LiteRT-LM model is present.
     */
    fun mediaPipeLlm(tier: DeviceTier): ModelSpec? =
        when (tier) {
            DeviceTier.LOW -> null
            DeviceTier.MID -> ModelSpec("gemma-e2b.task", "gemma-e2b@litert-lm")
            DeviceTier.HIGH -> ModelSpec("gemma-e4b.task", "gemma-e4b@litert-lm")
        }

    /**
     * The text-embedder variant for a tier, or `null` for [DeviceTier.LOW]. LOW degrades to the
     * deterministic bag-of-words rung today; when the Hybrid-delivery *bundled tiny embedder* ships it
     * becomes LOW's rung, replacing this `null`. MID/HIGH run EmbeddingGemma (~300M, comfortably within
     * their budget).
     */
    fun textEmbedder(tier: DeviceTier): ModelSpec? =
        when (tier) {
            DeviceTier.LOW -> null
            else -> ModelSpec("embeddinggemma.task", "embeddinggemma-300m@litert")
        }
}
