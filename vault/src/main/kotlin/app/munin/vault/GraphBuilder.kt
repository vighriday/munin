package app.munin.vault

import app.munin.core.model.Confidence
import app.munin.core.model.EdgeId
import app.munin.core.model.EdgeType
import app.munin.core.model.GraphEdge
import app.munin.core.model.GraphNode
import app.munin.core.model.MemoryObject
import app.munin.core.model.NodeKind
import java.time.Instant

/**
 * Builds the Memory Graph from persisted Memory Objects. Given a Memory Object it
 * derives both the typed **edges** connecting it to the creators / topics / sessions / content flowing
 * through the user's attention AND the first-class **nodes** those edges reference, writing them via
 * [GraphRepository]. This is what makes the graph EXIST at runtime — before this the schema + edge
 * vocabulary were present but nothing was ever written.
 *
 * Derivation is PURE ([edgesFor], [nodesFor]) so it is unit-testable with no DB. Node ids and edge ids
 * are deterministic, so re-persisting the same memory upserts the same rows (idempotent, no duplicates).
 */
class GraphBuilder(
    private val graph: GraphRepository,
) {
    /** Write every node + edge derivable from [memory]. Best-effort each; never throws. */
    suspend fun build(memory: MemoryObject) {
        // Nodes first so edge endpoints always resolve to a real node row.
        nodesFor(memory).forEach { runCatching { graph.addNode(it) } }
        edgesFor(memory).forEach { runCatching { graph.addEdge(it) } }
    }

    /** The first-class nodes for a Memory Object — the memory itself plus each entity it touches. */
    fun nodesFor(memory: MemoryObject): List<GraphNode> {
        val nodes = mutableListOf(GraphNode(memory.id.value, NodeKind.MEMORY, memoryLabel(memory)))

        memory.creator?.handle?.takeIf { it.isNotBlank() }?.let { handle ->
            nodes += GraphNode(creatorNode(handle), NodeKind.CREATOR, handle)
        }
        memory.topic?.value?.takeIf { it.isNotBlank() }?.let { topic ->
            nodes += GraphNode(topicNode(topic), NodeKind.TOPIC, topic)
        }
        memory.sessionId?.value?.let { session ->
            nodes += GraphNode(sessionNode(session), NodeKind.SESSION, session)
        }
        memory.contentFingerprint?.takeIf { it.isNotBlank() }?.let { fp ->
            nodes += GraphNode(contentNode(fp), NodeKind.ENTITY, "content:$fp")
        }
        return nodes
    }

    /** The typed edges for a Memory Object — deterministic, idempotent. */
    fun edgesFor(memory: MemoryObject): List<GraphEdge> {
        val memNode = memory.id.value
        val at = memory.createdAt
        val edges = mutableListOf<GraphEdge>()

        memory.creator?.handle?.takeIf { it.isNotBlank() }?.let { handle ->
            edges += edge(memNode, creatorNode(handle), EdgeType.CREATED_BY, at)
        }
        memory.topic?.value?.takeIf { it.isNotBlank() }?.let { topic ->
            edges += edge(memNode, topicNode(topic), EdgeType.BELONGS_TO_TOPIC, at)
        }
        memory.sessionId?.value?.let { session ->
            edges += edge(sessionNode(session), memNode, EdgeType.PART_OF_SESSION, at)
        }
        // A deduped rewatch links the canonical memory to the content identity it collapses onto.
        memory.contentFingerprint?.takeIf { it.isNotBlank() }?.let { fp ->
            edges += edge(memNode, contentNode(fp), EdgeType.SAME_CONTENT_AS, at)
        }
        return edges
    }

    private fun edge(
        from: String,
        to: String,
        type: EdgeType,
        at: Instant,
    ) = GraphEdge(
        // Deterministic id: same (from,type,to) always yields the same edge id ⇒ idempotent upsert.
        id = EdgeId("edge-${type.wire}-$from-$to"),
        fromNodeId = from,
        toNodeId = to,
        type = type,
        confidence = Confidence.CERTAIN,
        createdAt = at,
    )

    private companion object {
        /** A readable label for the memory node — its topic if known, else its summary, else its id. */
        fun memoryLabel(memory: MemoryObject): String =
            memory.topic?.value?.takeIf { it.isNotBlank() }
                ?: memory.summary?.value?.takeIf { it.isNotBlank() }
                ?: memory.id.value

        fun creatorNode(handle: String) = "creator-${handle.lowercase()}"

        fun topicNode(topic: String) = "topic-${topic.lowercase()}"

        fun sessionNode(session: String) = "session-$session"

        fun contentNode(fingerprint: String) = "content-$fingerprint"
    }
}
