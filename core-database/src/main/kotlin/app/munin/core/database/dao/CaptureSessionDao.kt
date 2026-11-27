package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.CaptureSessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CaptureSessionDao {
    /**
     * Create-only. REPLACE would delete+reinsert an existing row, resetting reel_count to 0 and
     * nulling ended_at whenever start() is re-issued for a reused/replayed session id.
     * IGNORE preserves counters accumulated by markEnded/incrementReelCount.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entity: CaptureSessionEntity)

    @Query("SELECT * FROM capture_session WHERE id = :id")
    suspend fun getById(id: String): CaptureSessionEntity?

    /** Newest-first sessions for the God View "Consumed" panel (grouped by app in the UI). */
    @Query("SELECT * FROM capture_session ORDER BY started_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<CaptureSessionEntity>>

    @Query("UPDATE capture_session SET ended_at = :endedAt WHERE id = :id")
    suspend fun markEnded(
        id: String,
        endedAt: Long,
    )

    /** Returns rows affected (0 ⇒ the session row didn't exist, so the bump was lost — surfaced). */
    @Query("UPDATE capture_session SET reel_count = reel_count + 1 WHERE id = :id")
    suspend fun incrementReelCount(id: String): Int

    /**
     * Ends every session still marked open, except [keepId], at its last saved reel's exit, or at its
     * start when it saved none. Returns how many sessions it closed.
     */
    @Query(
        """
        UPDATE capture_session
        SET ended_at = COALESCE(
            (SELECT MAX(exit_at) FROM watch_span WHERE watch_span.session_id = capture_session.id),
            started_at
        )
        WHERE ended_at IS NULL AND (:keepId IS NULL OR id != :keepId)
        """,
    )
    suspend fun closeStale(keepId: String?): Int

    @Query("SELECT COUNT(*) FROM capture_session")
    suspend fun count(): Long
}
