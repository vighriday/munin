package app.munin.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room mirror of a `GraphNode` (the explicit `graph_node` table). Promotes the graph's nodes from
 * implicit edge endpoints (bare `creator-…`/`topic-…` id strings) to first-class, queryable rows, so
 * the graph can answer "list every creator" / "what topics exist" without scanning edges. `kind`
 * stores the `NodeKind` name; `label` is the human-readable value (a creator handle, a topic string).
 *
 * Nodes are **derived + rebuildable** from source memories (the graph builder upserts them alongside
 * edges), so the id is deterministic and REPLACE-on-conflict keeps a node's latest label without
 * duplicating. Typed per-kind tables (`creator`/`topic`/`entity` with their own attributes) remain
 * phased until typed extraction runs — this single discriminated table is the right-sized backbone.
 */
@Entity(
    tableName = "graph_node",
    indices = [Index(value = ["kind"]), Index(value = ["label"])],
)
data class GraphNodeEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "label") val label: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
