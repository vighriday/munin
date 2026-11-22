package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.munin.core.database.entity.AiEventEntity
import app.munin.core.database.entity.AiFlightTotal
import kotlinx.coroutines.flow.Flow

/** The AI ledger: one row per AI call or network request. */
@Dao
interface AiEventDao {
    /** Stores a row and returns its sequence number. */
    @Insert
    suspend fun insert(event: AiEventEntity): Long

    /** Everything that left the phone, newest first. */
    @Query("SELECT * FROM ai_event WHERE left_device = 1 ORDER BY seq DESC LIMIT :limit")
    fun observeFlights(limit: Int): Flow<List<AiEventEntity>>

    /** Requests and bytes that left the phone since [sinceMs], per kind of data. */
    @Query(
        "SELECT data_origin, COUNT(*) AS calls, COALESCE(SUM(payload_bytes), 0) AS bytes FROM ai_event " +
            "WHERE left_device = 1 AND occurred_at >= :sinceMs GROUP BY data_origin",
    )
    fun observeFlightTotals(sinceMs: Long): Flow<List<AiFlightTotal>>

    /**
     * Removes old rows for work that stayed on the phone. A row that left the phone stays until the user
     * erases the vault, because it is the record of what was sent.
     */
    @Query("DELETE FROM ai_event WHERE left_device = 0 AND occurred_at < :cutoffMs")
    suspend fun purgeOnDeviceBefore(cutoffMs: Long): Int
}
