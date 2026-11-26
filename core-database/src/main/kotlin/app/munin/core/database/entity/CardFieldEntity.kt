package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One field of a typed Card, flattened from the extractor's `TypedExtraction`. One row per asserted
 * field — a Recipe's ingredients become N `ingredient` rows, ordered by [listIndex]; a scalar field
 * (a Product name) is one row with `listIndex = 0`. Each row carries its own confidence + provenance
 * so the Card UI can honor the under-claim discipline per field. Persisting this closes the
 * gap where the extractor produced typed structure and then discarded it. No raw media here — derived
 * structured text only.
 */
@Entity(
    tableName = "card_field",
    indices = [
        Index(value = ["memory_object_id", "card_kind"]),
        Index(value = ["prov_confidence"]),
    ],
)
data class CardFieldEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "memory_object_id") val memoryObjectId: String,
    @ColumnInfo(name = "card_kind") val cardKind: String,
    @ColumnInfo(name = "field_key") val fieldKey: String,
    @ColumnInfo(name = "value_text") val valueText: String?,
    @ColumnInfo(name = "value_num") val valueNum: Double?,
    @ColumnInfo(name = "list_index") val listIndex: Int,
    @ColumnInfo(name = "prov_confidence") val provConfidence: Double,
    @ColumnInfo(name = "prov_modality") val provModality: String?,
    @ColumnInfo(name = "prov_model_id") val provModelId: String?,
    @ColumnInfo(name = "prov_extractor_version") val provExtractorVersion: String,
    @ColumnInfo(name = "prov_signal_state") val provSignalState: String,
    @ColumnInfo(name = "prov_captured_at") val provCapturedAt: Long?,
    /** The tier of the engine that wrote this field. Null on older rows, which only the rules wrote. */
    @ColumnInfo(name = "prov_runner_tier") val provRunnerTier: String? = null,
    /** Why the privacy router ran it there, as comma-separated reason codes. */
    @ColumnInfo(name = "prov_reason_codes") val provReasonCodes: String? = null,
) {
    companion object {
        /**
         * The `card_kind` of a caption's English translation. Its rows sit beside the card's fields but
         * are never a field, a quiz fact, or part of the card's kind.
         */
        const val TRANSLATION_KIND = "TRANSLATION"
    }
}
