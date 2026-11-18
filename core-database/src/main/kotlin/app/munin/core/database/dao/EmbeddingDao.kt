package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.EmbeddingEntity

/**
 * Storage for Memory Object embeddings. kNN itself is computed
 * app-side over [all] (or a paged scan) so the index stays swappable and rebuildable; this
 * DAO is only the durable source of truth for vectors.
 */
@Dao
interface EmbeddingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: EmbeddingEntity)

    @Query("SELECT * FROM memory_embedding WHERE memory_id = :memoryId")
    suspend fun getById(memoryId: String): EmbeddingEntity?

    /** All vectors of a given dimensionality — the scan set for a brute-force kNN. */
    @Query("SELECT * FROM memory_embedding WHERE dims = :dims")
    suspend fun allWithDims(dims: Int): List<EmbeddingEntity>

    @Query("SELECT COUNT(*) FROM memory_embedding")
    suspend fun count(): Long

    @Query("DELETE FROM memory_embedding WHERE memory_id = :memoryId")
    suspend fun deleteById(memoryId: String)
}
