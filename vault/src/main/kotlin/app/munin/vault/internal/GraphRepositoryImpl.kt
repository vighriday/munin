package app.munin.vault.internal

import app.munin.core.common.MuninClock
import app.munin.core.database.dao.GraphEdgeDao
import app.munin.core.database.dao.GraphNodeDao
import app.munin.core.database.entity.GraphEdgeEntity
import app.munin.core.database.entity.GraphNodeEntity
import app.munin.core.model.GraphEdge
import app.munin.core.model.GraphNode
import app.munin.core.model.MemoryId
import app.munin.core.model.NodeKind
import app.munin.vault.GraphRepository
import javax.inject.Inject

/**
 * Room-backed [GraphRepository]. The graph node id for a Memory Object IS its memory id, so a
 * one-hop neighbor walk that lands on a `mem-` node yields a related memory. Nodes are now first-class
 * rows in `graph_node` (creators/topics/sessions/content), upserted by the graph builder alongside
 * edges, so the graph can be queried by node kind — not only traversed edge-first. Until the builder
 * runs, the tables are empty and reads return nothing — zero by design, not failure.
 */
internal class GraphRepositoryImpl
    @Inject
    constructor(
        private val edges: GraphEdgeDao,
        private val nodes: GraphNodeDao,
        private val clock: MuninClock,
    ) : GraphRepository {
        override suspend fun addEdge(edge: GraphEdge) {
            edges.insert(edge.toEntity())
        }

        override suspend fun addNode(node: GraphNode) {
            val now = clock.now().toEpochMilli()
            nodes.upsert(
                GraphNodeEntity(
                    id = node.id,
                    kind = node.kind.name,
                    label = node.label,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }

        override suspend fun relatedMemories(
            memoryId: MemoryId,
            limit: Int,
        ): List<MemoryId> =
            // Two-hop walk: this memory → shared creator/topic/content → sibling memories.
            runCatching { edges.relatedMemories(memoryId.value, limit).map(::MemoryId) }
                .getOrDefault(emptyList())

        override suspend fun nodesOfKind(
            kind: NodeKind,
            limit: Int,
        ): List<GraphNode> =
            runCatching { nodes.ofKind(kind.name, limit).map { it.toDomain() } }
                .getOrDefault(emptyList())

        override suspend fun edgeCount(): Long = runCatching { edges.count() }.getOrDefault(0L)

        override suspend fun nodeCount(): Long = runCatching { nodes.count() }.getOrDefault(0L)

        private fun GraphEdge.toEntity(): GraphEdgeEntity =
            GraphEdgeEntity(
                id = id.value,
                fromNodeId = fromNodeId,
                toNodeId = toNodeId,
                type = type.wire,
                confidence = confidence.value,
                createdAt = createdAt.toEpochMilli(),
            )

        private fun GraphNodeEntity.toDomain(): GraphNode =
            GraphNode(
                id = id,
                // A row written by our builder always carries a valid kind; guard defensively anyway.
                kind = runCatching { NodeKind.valueOf(kind) }.getOrDefault(NodeKind.ENTITY),
                label = label,
            )
    }
