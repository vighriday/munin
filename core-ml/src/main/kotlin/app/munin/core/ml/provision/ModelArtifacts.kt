package app.munin.core.ml.provision

import app.munin.core.ml.ModelCatalog
import app.munin.core.ml.ModelSpec
import app.munin.core.model.DeviceTier

/**
 * Maps a device tier to the concrete [ModelArtifact]s that must be provisioned for it, bridging model
 * SELECTION ([ModelCatalog]) to model DELIVERY ([ModelProvisioner]). LOW resolves to an empty list — it
 * runs no on-device model, so there is nothing to fetch and the deterministic rung answers.
 *
 * Integrity pins live in [pins] (modelId -> sha256 + size). It is EMPTY today: no canonical `.task`
 * artifact exists yet to hash, so artifacts provision UNPINNED (accepted-with-warning, and only from the
 * zero-network sources). Pinning here is MANDATORY before any network source is enabled — an unpinned
 * download is unsafe.
 */
object ModelArtifacts {
    private val pins: Map<String, Pair<String, Long>> = emptyMap()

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
