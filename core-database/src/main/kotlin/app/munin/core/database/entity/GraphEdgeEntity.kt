package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Room mirror of a `GraphEdge`. `type` stores the canonical `EdgeType.wire` string. */
@Entity(
    tableName = "graph_edge",
    indices = [Index(value = ["from_node_id"]), Index(value = ["to_node_id"]), Index(value = ["type"])],
)
data class GraphEdgeEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "from_node_id") val fromNodeId: String,
    @ColumnInfo(name = "to_node_id") val toNodeId: String,
    @ColumnInfo(name = "type") val type: String,
    @ColumnInfo(name = "confidence") val confidence: Float,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)
