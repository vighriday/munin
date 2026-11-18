package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One typed content signal derived from a captured frame or caption. A single
 * normalized table — so new signal types ship without a migration. An OCR line →
 * modality=TEXTUAL, signal_type=ocr_line; an object/scene tag → modality=VISUAL. The 512-d
 * embedding does NOT live here — it lives in [VectorEmbeddingEntity]. No raw frame is ever
 * stored: only the derived text/tags land here.
 */
@Entity(
    tableName = "media_signal",
    indices = [
        Index(value = ["memory_object_id", "signal_type"]),
        Index(value = ["prov_confidence"]),
        Index(value = ["ref_entity_id"]),
    ],
)
data class MediaSignalEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "memory_object_id") val memoryObjectId: String,
    @ColumnInfo(name = "modality") val modality: String,
    @ColumnInfo(name = "signal_type") val signalType: String,
    @ColumnInfo(name = "value_text") val valueText: String?,
    @ColumnInfo(name = "value_num") val valueNum: Double?,
    @ColumnInfo(name = "value_json") val valueJson: String?,
    @ColumnInfo(name = "ref_entity_id") val refEntityId: String?,
    @ColumnInfo(name = "ts_start_ms") val tsStartMs: Long?,
    @ColumnInfo(name = "ts_end_ms") val tsEndMs: Long?,
    @ColumnInfo(name = "prov_confidence") val provConfidence: Double,
    @ColumnInfo(name = "prov_extractor_version") val provExtractorVersion: String,
    @ColumnInfo(name = "prov_captured_at") val provCapturedAt: Long?,
)
