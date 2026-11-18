package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.munin.core.database.entity.AuditEntity
import kotlinx.coroutines.flow.Flow

/** Append-only access to the audit trail. No update/delete-by-field — history is immutable. */
@Dao
interface AuditDao {
    @Insert
    suspend fun insert(record: AuditEntity): Long

    @Insert
    suspend fun insertAll(records: List<AuditEntity>)

    /** Newest-first live tail for the panel's activity strip. */
    @Query("SELECT * FROM audit_log ORDER BY seq DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<AuditEntity>>

    /** Ordered history page for export (oldest-first), keyed by seq cursor to bound memory. */
    @Query("SELECT * FROM audit_log WHERE seq > :afterSeq ORDER BY seq ASC LIMIT :limit")
    suspend fun page(
        afterSeq: Long,
        limit: Int,
    ): List<AuditEntity>

    @Query("SELECT * FROM audit_log WHERE sessionId = :sessionId ORDER BY seq ASC")
    suspend fun forSession(sessionId: String): List<AuditEntity>

    @Query("SELECT COUNT(*) FROM audit_log")
    suspend fun count(): Long

    /** Retention hook — purge lines older than a cutoff (no policy enabled yet). */
    @Query("DELETE FROM audit_log WHERE occurredAt < :cutoffEpochMillis")
    suspend fun purgeOlderThan(cutoffEpochMillis: Long): Int
}
