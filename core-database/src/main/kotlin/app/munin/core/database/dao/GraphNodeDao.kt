package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.GraphNodeEntity

@Dao
interface GraphNodeDao {
    /** Upsert a node — deterministic id + REPLACE keeps one row per node with its latest label. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: GraphNodeEntity)

    @Query("SELECT * FROM graph_node WHERE id = :id")
    suspend fun getById(id: String): GraphNodeEntity?

    /** All nodes of one kind (e.g. every CREATOR), newest first — backs "list creators/topics". */
    @Query("SELECT * FROM graph_node WHERE kind = :kind ORDER BY created_at DESC LIMIT :limit")
    suspend fun ofKind(
        kind: String,
        limit: Int,
    ): List<GraphNodeEntity>

    @Query("SELECT COUNT(*) FROM graph_node")
    suspend fun count(): Long

    @Query("SELECT COUNT(*) FROM graph_node WHERE kind = :kind")
    suspend fun countOfKind(kind: String): Long
}
