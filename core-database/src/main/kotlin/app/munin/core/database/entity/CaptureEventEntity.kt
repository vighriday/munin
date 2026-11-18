package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Room mirror of a raw `CaptureEvent` emitted by the Recorder before extraction. */
@Entity(
    tableName = "capture_event",
    indices = [Index(value = ["session_id"]), Index(value = ["occurred_at"])],
)
data class CaptureEventEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "source_app") val sourceApp: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "on_screen_text") val onScreenText: String?,
    @ColumnInfo(name = "caption_text") val captionText: String?,
    @ColumnInfo(name = "creator_handle") val creatorHandle: String?,
    @ColumnInfo(name = "media_blob_id") val mediaBlobId: String?,
)
