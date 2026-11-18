package app.munin.core.database.entity

import androidx.room.ColumnInfo

/**
 * The per-field provenance envelope, embedded once per asserted field via
 * `@Embedded(prefix = "…")`. Persisting this is what lets a field's origin
 * be READ BACK TRUTHFULLY — before this, the Vault discarded provenance on write and fabricated a
 * fixed `persisted@1` stub on read, so every field lied about where it came from.
 *
 * This is the essential envelope the on-device Extractor actually produces. The broader columns
 * (visibility/retention/export_status/deletion_status) are owned by the retention subsystem and are
 * added there; nothing here is stubbed.
 */
data class PersistedProvenance(
    @ColumnInfo(name = "modality") val modality: String?,
    @ColumnInfo(name = "model_id") val modelId: String?,
    @ColumnInfo(name = "runner_tier") val runnerTier: String?,
    @ColumnInfo(name = "extractor_version") val extractorVersion: String?,
    @ColumnInfo(name = "confidence") val confidence: Float?,
    @ColumnInfo(name = "signal_state") val signalState: String?,
    @ColumnInfo(name = "captured_at") val capturedAt: Long?,
) {
    /** True when a value was actually persisted for this field (some provenance exists). */
    val isPresent: Boolean get() = modality != null || extractorVersion != null

    companion object {
        /** Absent-field provenance: nothing was extracted, so nothing is claimed. */
        val ABSENT = PersistedProvenance(null, null, null, null, null, null, null)
    }
}
