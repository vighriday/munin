package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One capture **session** — a continuous scroll sitting in one app. Groups the
 * God View "Consumed" panel: app → session (this timestamped block) → its reels. Cheap metadata;
 * `reel_count` is a denormalized tally kept in sync as spans are ingested. `ended_at` is null while
 * the session is still active (the panel shows it as "in progress").
 */
@Entity(
    tableName = "capture_session",
    indices = [Index("source_app"), Index("started_at")],
)
data class CaptureSessionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "source_app") val sourceApp: String,
    @ColumnInfo(name = "package_name") val packageName: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "ended_at") val endedAt: Long?,
    @ColumnInfo(name = "reel_count") val reelCount: Int,
)
