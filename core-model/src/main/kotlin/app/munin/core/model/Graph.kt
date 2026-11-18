package app.munin.core.model

import java.time.Instant

/**
 * The **canonical, closed** Memory Graph edge vocabulary. Edge names are
 * `lowercase_snake_case` and this 12-member set is the single source of truth
 * (EdgeType ↔ stored-string mapping). Nothing outside this enum is a
 * legal edge; [wire] is the exact string persisted in `graph_edge.type`.
 */
enum class EdgeType(val wire: String) {
    WATCHED("watched"),
    CREATED_BY("created_by"),
    MENTIONS("mentions"),
    BELONGS_TO_TOPIC("belongs_to_topic"),
    USES_SOUND("uses_sound"),
    SIMILAR_TO("similar_to"),
    SAME_CONTENT_AS("same_content_as"),
    CO_OCCURS_WITH("co_occurs_with"),
    REPOST_OF("repost_of"),
    PART_OF_SESSION("part_of_session"),
    APPEARS_IN("appears_in"),
    DERIVED_FROM("derived_from"),
    ;

    companion object {
        private val byWire: Map<String, EdgeType> = entries.associateBy(EdgeType::wire)

        /** Parse a stored wire string back to an [EdgeType], or `null` if unknown. */
        fun fromWire(wire: String): EdgeType? = byWire[wire]
    }
}

/** A node in the Memory Graph — a Memory Object or a deduplicated content-identity. */
data class GraphNode(
    val id: String,
    val kind: NodeKind,
    val label: String,
)

enum class NodeKind { MEMORY, CREATOR, TOPIC, ENTITY, SOUND, SESSION }

/**
 * A directed, typed, confidence-scored relationship between two nodes. Inferred
 * edges are rebuildable from source-of-truth (they carry their [confidence]).
 */
data class GraphEdge(
    val id: EdgeId,
    val fromNodeId: String,
    val toNodeId: String,
    val type: EdgeType,
    val confidence: Confidence,
    val createdAt: Instant,
)
