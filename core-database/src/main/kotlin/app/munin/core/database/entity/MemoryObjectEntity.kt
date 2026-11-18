package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room mirror of the domain `MemoryObject`. Enums are stored as their name/wire
 * strings, `Instant` as epoch-millis `Long`, and ids as `String` (UUIDv7). The
 * domain never sees this type — the Vault maps across the boundary.
 *
 * `content_fingerprint` is indexed for the dedup lookup: re-watching the same
 * reel finds the existing row by fingerprint and bumps `watch_count` instead of duplicating.
 */
@Entity(
    tableName = "memory_object",
    indices = [
        Index(value = ["content_fingerprint"]),
        Index(value = ["creator_handle"]), // query-by-creator (Creator page)
        Index(value = ["topic"]), // query-by-topic (Topic page)
    ],
)
data class MemoryObjectEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "content_fingerprint") val contentFingerprint: String?,
    @ColumnInfo(name = "watch_count") val watchCount: Int,
    @ColumnInfo(name = "source_app") val sourceApp: String,
    @ColumnInfo(name = "captured_at") val capturedAt: Long,
    @ColumnInfo(name = "observation_mode") val observationMode: String,
    @ColumnInfo(name = "session_id") val sessionId: String?,
    @ColumnInfo(name = "creator_id") val creatorId: String?,
    @ColumnInfo(name = "creator_handle") val creatorHandle: String?,
    @ColumnInfo(name = "summary") val summary: String?,
    @Embedded(prefix = "summary_prov_") val summaryProvenance: PersistedProvenance,
    @ColumnInfo(name = "transcript") val transcript: String?,
    @Embedded(prefix = "transcript_prov_") val transcriptProvenance: PersistedProvenance,
    @ColumnInfo(name = "on_screen_text") val onScreenText: String?,
    @Embedded(prefix = "on_screen_text_prov_") val onScreenTextProvenance: PersistedProvenance,
    @ColumnInfo(name = "topic") val topic: String?,
    @Embedded(prefix = "topic_prov_") val topicProvenance: PersistedProvenance,
    @ColumnInfo(name = "extraction_kind") val extractionKind: String,
    @ColumnInfo(name = "sensitivity_category") val sensitivityCategory: String,
    @ColumnInfo(name = "media_blob_id") val mediaBlobId: String?,
    @ColumnInfo(name = "media_mime") val mediaMime: String?,
    @ColumnInfo(name = "media_size") val mediaSize: Long?,
    @ColumnInfo(name = "media_duration_ms") val mediaDurationMs: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
