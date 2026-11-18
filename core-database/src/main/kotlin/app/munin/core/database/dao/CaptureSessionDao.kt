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

    @Query("SELECT COUNT(*) FROM capture_session")
    suspend fun count(): Long
}
