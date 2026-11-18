package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A durable enrichment job on the Vault's ingestion queue.
 * WorkManager drains it; each job is processed **exactly once** via a unique
 * [idempotencyKey], retried with backoff on failure, and dead-lettered after a max attempt
 * count. Survives process death because it is a table, not in-memory state.
 */
@Entity(
    tableName = "ingestion_job",
    indices = [
        Index(value = ["idempotency_key"], unique = true),
        Index(value = ["status"]),
        Index(value = ["next_attempt_at"]),
    ],
)
data class IngestionJobEntity(
    @PrimaryKey val id: String,
    /** Stable key derived from the source (e.g. watchSpanId) — dedupes re-submissions. */
    @ColumnInfo(name = "idempotency_key") val idempotencyKey: String,
    @ColumnInfo(name = "watch_span_id") val watchSpanId: String?,
    @ColumnInfo(name = "memory_id") val memoryId: String?,
    /** PENDING | RUNNING | DONE | FAILED | DEAD (see IngestionStatus). */
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "attempts") val attempts: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Earliest time the drainer should retry this job (backoff), epoch-millis. */
    @ColumnInfo(name = "next_attempt_at") val nextAttemptAt: Long,
    @ColumnInfo(name = "last_error") val lastError: String?,
)
