package app.munin.vault

import app.munin.core.model.GraphEdge
import app.munin.core.model.GraphNode
import app.munin.core.model.MemoryId
import app.munin.core.model.NodeKind

/**
 * The Memory Graph's read/write surface. Edges connect a Memory Object to the
 * creators / topics / entities flowing through it; nodes are the first-class endpoints those edges
 * reference. Recall's graph leg walks edges to surface related memories, and the Mirror reasons over
 * the structure.
 *
 * Writing is wired by the graph builder on extraction; until memories flow the graph is empty and the
 * reads honestly return nothing (the Recall graph leg contributes zero, by design, not by bug). The
 * interface is real so the fusion engine can depend on it today.
 */
interface GraphRepository {
    /** Persist an edge (idempotent by edge identity). */
    suspend fun addEdge(edge: GraphEdge)

    /** Persist/refresh a node (idempotent by node id) — the first-class `graph_node` row. */
    suspend fun addNode(node: GraphNode)

    /** Memory ids one hop from [memoryId] through any edge — Recall's graph leg. */
    suspend fun relatedMemories(
        memoryId: MemoryId,
        limit: Int = DEFAULT_LIMIT,
    ): List<MemoryId>

    /** Every node of one [kind] (e.g. all CREATOR nodes) — "list the creators/topics in your graph". */
    suspend fun nodesOfKind(
        kind: NodeKind,
        limit: Int = DEFAULT_LIMIT,
    ): List<GraphNode>

    /** Total edges — lets the God View / tests see whether the graph is populated yet. */
    suspend fun edgeCount(): Long

    /** Total nodes — companion signal to [edgeCount] for graph population. */
    suspend fun nodeCount(): Long

    companion object {
        const val DEFAULT_LIMIT = 20
    }
}
