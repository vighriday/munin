package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.RevisitStateEntity

/**
 * The auto-Revisit queue's data access (automation T2). Candidates are chosen from real behavioral signals —
 * a reel the user replayed, interacted with, lingered on (DEEP), or gave high attention — excluding
 * SENSITIVE/EXCLUDED memories and anything the user dismissed. Pure Vault-side; Munin acting on its
 * own data, never another app.
 */
@Dao
interface RevisitDao {
    @Query(
        "SELECT DISTINCT ws.memory_id FROM watch_span ws " +
            "JOIN memory_object mo ON mo.id = ws.memory_id " +
            "LEFT JOIN revisit_state rs ON rs.memory_object_id = ws.memory_id " +
            "WHERE ws.memory_id IS NOT NULL " +
            "AND (ws.was_replayed = 1 OR ws.interacted = 1 OR ws.dwell_bucket = 'DEEP' " +
            "OR ws.attention_score >= :minAttention) " +
            "AND mo.sensitivity_category NOT IN ('HEALTH','FINANCIAL','SEXUAL','MINOR') " +
            "AND (rs.status IS NULL OR rs.status != 'DISMISSED') " +
            "ORDER BY ws.attention_score DESC LIMIT :limit",
    )
    suspend fun revisitCandidates(
        minAttention: Float,
        limit: Int,
    ): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setState(state: RevisitStateEntity)

    @Query("SELECT * FROM revisit_state WHERE memory_object_id = :memoryObjectId")
    suspend fun stateFor(memoryObjectId: String): RevisitStateEntity?

    @Query("DELETE FROM revisit_state WHERE memory_object_id = :memoryObjectId")
    suspend fun deleteByMemory(memoryObjectId: String)
}
