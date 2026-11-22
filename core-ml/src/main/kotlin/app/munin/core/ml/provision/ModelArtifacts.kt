package app.munin.core.ml.provision

import app.munin.core.ml.ModelCatalog
import app.munin.core.ml.ModelSpec
import app.munin.core.ml.download.ModelDownloads
import app.munin.core.model.DeviceTier

/**
 * Maps a device tier to the concrete [ModelArtifact]s that must be provisioned for it, bridging model
 * SELECTION ([ModelCatalog]) to model DELIVERY ([ModelProvisioner]). LOW resolves to an empty list — it
 * runs no on-device model, so there is nothing to fetch and the deterministic rung answers.
 *
 * Integrity pins come from [ModelDownloads]: every model Munin can fetch is pinned to its exact size and
 * SHA-256, and the same pin applies to a copy the user hands over. A model with no download (the
 * EmbeddingGemma `.task`) stays unpinned and is accepted with a warning, from zero-network sources only.
 */
object ModelArtifacts {
    private val pins: Map<String, Pair<String, Long>> =
        ModelDownloads.all.associate { it.spec.modelId to (it.sha256 to it.sizeBytes) }

    /** Wrap a selected [spec] with its integrity pin, if one is registered (else unpinned). */
    fun artifact(spec: ModelSpec): ModelArtifact {
        val pin = pins[spec.modelId]
        return ModelArtifact(fileName = spec.fileName, sha256 = pin?.first, sizeBytes = pin?.second)
    }

    /** The artifacts a [tier] needs on device: its embedder + generative variant (each may be absent). */
    fun forTier(tier: DeviceTier): List<ModelArtifact> =
        listOfNotNull(
            ModelCatalog.textEmbedder(tier),
            ModelCatalog.generativeLlm(tier),
        ).map(::artifact)
}
