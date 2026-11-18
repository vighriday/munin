package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.VectorEmbeddingEntity

/**
 * Durable source of truth for embedding vectors across spaces. The app-side
 * brute-force kNN scans one space at a time via [allBySpace]; the index stays swappable and
 * rebuildable from these rows.
 */
@Dao
interface VectorEmbeddingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: VectorEmbeddingEntity)

    /** All vectors in one space (e.g. VISION_512) — the scan set for a brute-force kNN in that space. */
    @Query("SELECT * FROM vector_embedding WHERE space = :space")
    suspend fun allBySpace(space: String): List<VectorEmbeddingEntity>

    @Query("SELECT * FROM vector_embedding WHERE memory_object_id = :memoryObjectId AND space = :space LIMIT 1")
    suspend fun getByMemoryAndSpace(
        memoryObjectId: String,
        space: String,
    ): VectorEmbeddingEntity?

    @Query("SELECT COUNT(*) FROM vector_embedding")
    suspend fun count(): Long

    @Query("DELETE FROM vector_embedding WHERE memory_object_id = :memoryObjectId")
    suspend fun deleteByMemory(memoryObjectId: String)
}
