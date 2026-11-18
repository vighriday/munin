package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room mirror of a domain `WatchSpan` — the Recorder's per-reel attention record, written
 * synchronously on span close. Optionally linked to a `memory_object`
 * (`memory_id`) once extraction mints one; the span itself carries the lightweight signals.
 * Interactions are stored as a CSV of enum names, frames as a count (frame bytes are
 * ephemeral and never persisted unless the user opts into frame retention).
 */
@Entity(
    tableName = "watch_span",
    indices = [
        Index(value = ["session_id"]),
        Index(value = ["memory_id"]),
        Index(value = ["enter_at"]),
    ],
)
data class WatchSpanEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "memory_id") val memoryId: String?,
    @ColumnInfo(name = "source_app") val sourceApp: String,
    @ColumnInfo(name = "enter_at") val enterAt: Long,
    @ColumnInfo(name = "exit_at") val exitAt: Long,
    @ColumnInfo(name = "dwell_ms") val dwellMs: Long,
    @ColumnInfo(name = "loop_count") val loopCount: Int,
    @ColumnInfo(name = "was_replayed") val wasReplayed: Boolean,
    @ColumnInfo(name = "interacted") val interacted: Boolean,
    @ColumnInfo(name = "interactions") val interactions: String,
    @ColumnInfo(name = "exit_velocity") val exitVelocity: Float,
    @ColumnInfo(name = "content_hash") val contentHash: String?,
    @ColumnInfo(name = "creator_handle") val creatorHandle: String?,
    @ColumnInfo(name = "caption_text") val captionText: String?,
    @ColumnInfo(name = "is_ad") val isAd: Boolean,
    @ColumnInfo(name = "frame_count") val frameCount: Int,
    @ColumnInfo(name = "dwell_bucket") val dwellBucket: String,
    @ColumnInfo(name = "device_stillness") val deviceStillness: Float,
    @ColumnInfo(name = "attention_score") val attentionScore: Float,
)
