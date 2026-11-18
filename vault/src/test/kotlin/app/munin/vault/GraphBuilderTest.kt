package app.munin.vault

import app.munin.core.model.Asserted
import app.munin.core.model.Confidence
import app.munin.core.model.CreatorId
import app.munin.core.model.CreatorRef
import app.munin.core.model.EdgeType
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SessionId
import app.munin.core.model.SignalState
import app.munin.core.model.SourceApp
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant

/**
 * Proves the Memory Graph edges are DERIVED correctly and deterministically from a Memory Object,
 * with no database. Idempotency (stable edge ids) is what lets re-persist upsert
 * rather than duplicate.
 */
class GraphBuilderTest {
    private val at = Instant.parse("2026-07-13T00:00:00Z")
    private val builder = GraphBuilder(NoOpGraph)

    private fun asserted(value: String) =
        Asserted(
            value = value,
            confidence = Confidence(0.9f),
            signalState = SignalState.OK,
            provenance = Provenance(Modality.CAPTION, null, RunnerTier.ON_DEVICE_HIGH, null, "v@1", at),
        )

    private fun memory() =
        MemoryObject(
            id = MemoryId("mem-1"),
            sourceApp = SourceApp.INSTAGRAM_REELS,
            capturedAt = at,
            sessionId = SessionId("sess-1"),
            creator = CreatorRef(CreatorId.new(), "SampleMaker"),
            topic = asserted("cooking"),
            contentFingerprint = "hash-1",
        )

    @Test
    fun `derives creator, topic, session and content edges`() {
        val edges = builder.edgesFor(memory())
        val types = edges.map { it.type }

        assertThat(types).containsExactly(
            EdgeType.CREATED_BY,
            EdgeType.BELONGS_TO_TOPIC,
            EdgeType.PART_OF_SESSION,
            EdgeType.SAME_CONTENT_AS,
        )
    }

    @Test
    fun `creator node id is normalized lowercase so casing variants converge`() {
        val edge = builder.edgesFor(memory()).first { it.type == EdgeType.CREATED_BY }
        assertThat(edge.fromNodeId).isEqualTo("mem-1")
        assertThat(edge.toNodeId).isEqualTo("creator-samplemaker")
    }

    @Test
    fun `edge ids are deterministic (idempotent upsert)`() {
        val first = builder.edgesFor(memory()).map { it.id.value }.toSet()
        val second = builder.edgesFor(memory()).map { it.id.value }.toSet()
        assertThat(second).isEqualTo(first)
    }

    @Test
    fun `a memory with no creator, topic, session or content yields no edges`() {
        val bare =
            MemoryObject(id = MemoryId("mem-9"), sourceApp = SourceApp.YOUTUBE_SHORTS, capturedAt = at)
        assertThat(builder.edgesFor(bare)).isEmpty()
    }

    @Test
    fun `derives a first-class node for the memory and each entity it touches`() {
        val nodes = builder.nodesFor(memory())
        val byKind = nodes.associateBy { it.kind }

        assertThat(byKind.keys).containsExactly(
            app.munin.core.model.NodeKind.MEMORY,
            app.munin.core.model.NodeKind.CREATOR,
            app.munin.core.model.NodeKind.TOPIC,
            app.munin.core.model.NodeKind.SESSION,
            app.munin.core.model.NodeKind.ENTITY,
        )
        // Node ids match the edge endpoints exactly, so a node row backs every edge endpoint.
        assertThat(byKind[app.munin.core.model.NodeKind.CREATOR]!!.id).isEqualTo("creator-samplemaker")
        assertThat(byKind[app.munin.core.model.NodeKind.CREATOR]!!.label).isEqualTo("SampleMaker")
        assertThat(byKind[app.munin.core.model.NodeKind.MEMORY]!!.id).isEqualTo("mem-1")
    }

    @Test
    fun `a bare memory still yields its own memory node (never edgeless-and-nodeless)`() {
        val bare =
            MemoryObject(id = MemoryId("mem-9"), sourceApp = SourceApp.YOUTUBE_SHORTS, capturedAt = at)
        val nodes = builder.nodesFor(bare)
        assertThat(nodes).hasSize(1)
        assertThat(nodes.single().kind).isEqualTo(app.munin.core.model.NodeKind.MEMORY)
    }

    @Test
    fun `node ids are deterministic (idempotent upsert)`() {
        val first = builder.nodesFor(memory()).map { it.id }.toSet()
        val second = builder.nodesFor(memory()).map { it.id }.toSet()
        assertThat(second).isEqualTo(first)
    }

    private object NoOpGraph : GraphRepository {
        override suspend fun addEdge(edge: app.munin.core.model.GraphEdge) = Unit

        override suspend fun addNode(node: app.munin.core.model.GraphNode) = Unit

        override suspend fun relatedMemories(
            memoryId: MemoryId,
            limit: Int,
        ): List<MemoryId> = emptyList()

        override suspend fun nodesOfKind(
            kind: app.munin.core.model.NodeKind,
            limit: Int,
        ): List<app.munin.core.model.GraphNode> = emptyList()

        override suspend fun edgeCount(): Long = 0

        override suspend fun nodeCount(): Long = 0
    }
}
