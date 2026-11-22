package app.munin.vault

import app.munin.core.model.MemoryId
import app.munin.core.model.RunnerTier

/**
 * A single flattened Card field ready to persist — the vault-neutral hand-off type so the extractor
 * (which knows the typed-extraction shape) can flatten, and the vault (which owns DB access) can
 * persist, without the extractor reaching past the vault boundary into the DAO layer. Callers are
 * expected to have already dropped absent / SUPPRESSED-confidence fields (under-claim discipline).
 */
data class CardFieldRecord(
    val cardKind: String,
    val fieldKey: String,
    val valueText: String,
    val valueNum: Double?,
    val listIndex: Int,
    val confidence: Float,
    val modality: String?,
    val modelId: String?,
    val extractorVersion: String,
    val signalState: String,
    val capturedAtMs: Long?,
    // The tier of the engine that wrote this field and the router's reasons, for its provenance chip.
    val runnerTier: RunnerTier = RunnerTier.ON_DEVICE_LOW,
    val routingReasons: List<String> = emptyList(),
)

/** Persists flattened typed-Card fields for a memory. The impl is `internal` to the vault. */
interface CardWriter {
    suspend fun write(
        memoryId: MemoryId,
        fields: List<CardFieldRecord>,
    )
}
