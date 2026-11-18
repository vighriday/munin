package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.CardFieldEntity

/**
 * Durable store for the flattened typed-Card fields (one row per asserted field). Written post-commit
 * by the extractor's realtime sink; read by the Knowledge surfaces to assemble Cards.
 */
@Dao
interface CardFieldDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(fields: List<CardFieldEntity>)

    @Query(
        "SELECT * FROM card_field WHERE memory_object_id = :memoryObjectId " +
            "ORDER BY card_kind, field_key, list_index",
    )
    suspend fun forMemory(memoryObjectId: String): List<CardFieldEntity>

    /**
     * High-confidence card fields across ALL memories — the eligible pool for the Recall Challenge
     * quiz. Uses the `prov_confidence` index. Joins `memory_object` to exclude sensitive-category
     * memories (HEALTH/FINANCIAL/SEXUAL/MINOR) so a quiz never surfaces a sensitive fact — the same
     * gate the aggregation pages use. Only text-valued fields are eligible (a quiz answer is text).
     */
    @Query(
        "SELECT cf.* FROM card_field cf " +
            "JOIN memory_object mo ON mo.id = cf.memory_object_id " +
            "WHERE cf.prov_confidence >= :minConfidence AND cf.value_text IS NOT NULL " +
            "AND mo.sensitivity_category NOT IN ('HEALTH','FINANCIAL','SEXUAL','MINOR') " +
            "ORDER BY cf.prov_confidence DESC LIMIT :limit",
    )
    suspend fun highConfidenceFields(
        minConfidence: Double,
        limit: Int,
    ): List<CardFieldEntity>

    @Query("DELETE FROM card_field WHERE memory_object_id = :memoryObjectId")
    suspend fun deleteByMemory(memoryObjectId: String)
}
