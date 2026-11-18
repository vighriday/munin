package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.CaptureEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CaptureEventDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CaptureEventEntity)

    @Query("SELECT * FROM capture_event WHERE session_id = :sessionId ORDER BY occurred_at ASC")
    fun observeBySession(sessionId: String): Flow<List<CaptureEventEntity>>

    @Query("SELECT * FROM capture_event ORDER BY occurred_at DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<CaptureEventEntity>

    @Query("SELECT COUNT(*) FROM capture_event")
    fun observeCount(): Flow<Int>

    /** Count events for a session — used to assert scoped cascade behaviour. */
    @Query("SELECT COUNT(*) FROM capture_event WHERE session_id = :sessionId")
    suspend fun countForSession(sessionId: String): Int
}
