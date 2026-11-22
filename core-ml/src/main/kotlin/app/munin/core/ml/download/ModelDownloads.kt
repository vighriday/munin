package app.munin.core.ml.download

import app.munin.core.ml.ModelCatalog
import app.munin.core.ml.ModelSpec
import app.munin.core.model.DeviceTier

/** A model Munin can fetch: an exact revision, pinned to its exact size and SHA-256. */
data class ModelDownload(
    val spec: ModelSpec,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
)

/**
 * The Gemma 4 models, Apache-2.0 and ungated, in LiteRT-LM format. URLs name a commit rather than a
 * branch, so a file can't change underneath the pin.
 */
object ModelDownloads {
    private const val HUB = "https://huggingface.co/litert-community"

    val GEMMA_4_E2B =
        ModelDownload(
            spec = ModelCatalog.GEMMA_4_E2B,
            url =
                "$HUB/gemma-4-E2B-it-litert-lm/resolve/2d74ac41a33d7da82f39f7d5720a04c68514a103/" +
                    ModelCatalog.GEMMA_4_E2B.fileName,
            sizeBytes = 2_588_147_712,
            sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
        )

    val GEMMA_4_E4B =
        ModelDownload(
            spec = ModelCatalog.GEMMA_4_E4B,
            url =
                "$HUB/gemma-4-E4B-it-litert-lm/resolve/f254b5ba6e36f7d89cc7892e268e9877bc20f0a0/" +
                    ModelCatalog.GEMMA_4_E4B.fileName,
            sizeBytes = 3_659_530_240,
            sha256 = "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0",
        )

    val all: List<ModelDownload> = listOf(GEMMA_4_E2B, GEMMA_4_E4B)

    /** The Gemma model for a tier, or null for a tier that runs no generative model. */
    fun gemma(tier: DeviceTier): ModelDownload? =
        when (tier) {
            DeviceTier.LOW -> null
            DeviceTier.MID -> GEMMA_4_E2B
            DeviceTier.HIGH -> GEMMA_4_E4B
        }
}
