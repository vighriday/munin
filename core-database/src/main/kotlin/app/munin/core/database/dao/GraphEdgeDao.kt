package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.GraphEdgeEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface GraphEdgeDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: GraphEdgeEntity)

    @Query("SELECT * FROM graph_edge WHERE from_node_id = :nodeId")
    suspend fun edgesFrom(nodeId: String): List<GraphEdgeEntity>

    /** Neighbor node ids one hop from [nodeId] in EITHER direction (undirected walk). */
    @Query(
        "SELECT to_node_id FROM graph_edge WHERE from_node_id = :nodeId " +
            "UNION SELECT from_node_id FROM graph_edge WHERE to_node_id = :nodeId LIMIT :limit",
    )
    suspend fun neighbors(
        nodeId: String,
        limit: Int,
    ): List<String>

    /**
     * Sibling MEMORY nodes two hops from [memoryNode]: memory → (shared creator/topic/content) →
     * other memories. This is Recall's graph leg — "other things connected to this one" — since the
     * graph connects memories to shared entities, not memory-to-memory directly. Excludes the seed.
     */
    @Query(
        "SELECT DISTINCT e2.from_node_id AS mem FROM graph_edge e1 " +
            "JOIN graph_edge e2 ON e1.to_node_id = e2.to_node_id AND e1.type = e2.type " +
            "WHERE e1.from_node_id = :memoryNode AND e2.from_node_id != :memoryNode LIMIT :limit",
    )
    suspend fun relatedMemories(
        memoryNode: String,
        limit: Int,
    ): List<String>

    @Query("SELECT COUNT(*) FROM graph_edge")
    suspend fun count(): Long

    @Query("SELECT * FROM graph_edge WHERE type = :type")
    fun observeByType(type: String): Flow<List<GraphEdgeEntity>>
}
