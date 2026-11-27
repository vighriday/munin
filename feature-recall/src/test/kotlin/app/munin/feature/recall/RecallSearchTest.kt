package app.munin.feature.recall

import app.munin.core.common.AppResult
import app.munin.core.common.asSuccess
import app.munin.core.model.CreatorId
import app.munin.core.model.CreatorRef
import app.munin.core.model.GraphEdge
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.vault.GraphRepository
import app.munin.vault.MemoryRepository
import app.munin.vault.Neighbor
import app.munin.vault.VectorIndex
import app.munin.vault.WatchSpanRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

/**
 * The hybrid Recall engine: semantic + lexical + behavioral + graph legs fused by
 * RRF. Verifies hits are hydrated, dangling ids dropped, blank short-circuits, an index failure
 * degrades gracefully, lexical/behavioral legs contribute, and the fusion surfaces multi-leg hits —
 * all with fakes, no Android, no model.
 */
class RecallSearchTest {
    private val memoriesById = mutableMapOf<String, MemoryObject>()
    private var neighbors: List<Neighbor> = emptyList()
    private var lexicalHits: List<String> = emptyList()
    private var behavioralHits: List<String> = emptyList()
    private var queryFails = false

    private val vectorIndex =
        object : VectorIndex {
            override suspend fun index(
                id: MemoryId,
                text: String,
            ): AppResult<Unit> = Unit.asSuccess()

            override suspend fun query(
                text: String,
                k: Int,
            ): AppResult<List<Neighbor>> =
                if (queryFails) {
                    AppResult.Failure(app.munin.core.common.MuninError.Storage("boom", null))
                } else {
                    neighbors.asSuccess()
                }

            override suspend fun remove(id: MemoryId): AppResult<Unit> = Unit.asSuccess()

            override suspend fun size(): Long = memoriesById.size.toLong()
        }

    private val memoryRepo =
        object : MemoryRepository {
            override fun observeRecent(limit: Int): Flow<List<MemoryObject>> = flowOf(memoriesById.values.toList())

            override fun observeRecentNonSensitive(limit: Int): Flow<List<MemoryObject>> =
                flowOf(
                    memoriesById.values.toList(),
                )

            override fun observeCount(): Flow<Int> = flowOf(memoriesById.size)

            override suspend fun countCapturedBetween(
                fromMs: Long,
                toMs: Long,
            ): Int = 0

            override suspend fun getById(id: MemoryId): MemoryObject? = memoriesById[id.value]

            override suspend fun findByContentFingerprint(fingerprint: String): MemoryObject? =
                memoriesById.values.firstOrNull { it.contentFingerprint == fingerprint }

            override suspend fun searchLexical(
                query: String,
                limit: Int,
            ): List<MemoryId> = lexicalHits.map(::MemoryId)

            override suspend fun incrementWatchCount(id: MemoryId): AppResult<Unit> = Unit.asSuccess()

            override suspend fun save(memory: MemoryObject): AppResult<Unit> {
                memoriesById[memory.id.value] = memory
                return Unit.asSuccess()
            }

            override suspend fun saveWithSpanLink(
                memory: MemoryObject,
                spanId: String,
            ): AppResult<Unit> {
                memoriesById[memory.id.value] = memory
                return Unit.asSuccess()
            }

            override suspend fun delete(id: MemoryId): AppResult<Unit> {
                memoriesById.remove(id.value)
                return Unit.asSuccess()
            }
        }

    private val watchSpanRepo =
        object : WatchSpanRepository {
            override suspend fun save(span: WatchSpan): AppResult<Unit> = Unit.asSuccess()

            override suspend fun getById(id: WatchSpanId): WatchSpan? = null

            override suspend fun forSession(sessionId: SessionId): List<WatchSpan> = emptyList()

            override fun observeRecent(limit: Int): Flow<List<WatchSpan>> = flowOf(emptyList())

            override suspend fun recentSnapshot(limit: Int): List<WatchSpan> = emptyList()

            override suspend fun between(
                fromMs: Long,
                toMs: Long,
                limit: Int,
            ): List<WatchSpan> = emptyList()

            override suspend fun topByAttention(limit: Int): List<String> = behavioralHits

            override suspend fun linkToMemory(
                spanId: WatchSpanId,
                memoryId: String,
            ): AppResult<Unit> = Unit.asSuccess()
        }

    // Graph has no edges yet — the leg is honestly empty.
    private val graphRepo =
        object : GraphRepository {
            override suspend fun addEdge(edge: GraphEdge) = Unit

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

    private val noopLogger =
        object : app.munin.core.common.MuninLogger {
            override fun d(
                tag: String,
                message: String,
            ) = Unit

            override fun i(
                tag: String,
                message: String,
            ) = Unit

            override fun w(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit

            override fun e(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit
        }

    private val search = RecallSearch(vectorIndex, memoryRepo, watchSpanRepo, graphRepo, noopLogger)

    private fun memory(
        id: String,
        creator: String,
    ) = MemoryObject(
        id = MemoryId(id),
        sourceApp = SourceApp.INSTAGRAM_REELS,
        capturedAt = Instant.parse("2026-07-13T00:00:00Z"),
        creator = CreatorRef(CreatorId.new(), creator),
    )

    @Test
    fun `semantic hits are hydrated in rank order with a leg-labelled why`() =
        runTest {
            memoriesById["m1"] = memory("m1", "alice")
            memoriesById["m2"] = memory("m2", "bob")
            neighbors = listOf(Neighbor(MemoryId("m2"), 0.9f), Neighbor(MemoryId("m1"), 0.4f))

            val results = search.search("pasta")

            // Only the semantic leg fires here, so RRF preserves its order.
            assertThat(results.map { it.memory.id.value }).containsExactly("m2", "m1").inOrder()
            assertThat(results.first().why.any { it.contains("semantic") }).isTrue()
            assertThat(results.first().why.any { it.contains("bob") }).isTrue()
        }

    @Test
    fun `an item found by multiple legs outranks a single-leg item (RRF)`() =
        runTest {
            memoriesById["m1"] = memory("m1", "alice")
            memoriesById["m2"] = memory("m2", "bob")
            // m2 is only #1 semantically; m1 is found by BOTH lexical and behavioral.
            neighbors = listOf(Neighbor(MemoryId("m2"), 0.99f))
            lexicalHits = listOf("m1")
            behavioralHits = listOf("m1")

            val results = search.search("pasta")

            assertThat(results.map { it.memory.id.value }).containsExactly("m1", "m2").inOrder()
            assertThat(results.first().why.any { it.contains("lexical") }).isTrue()
            assertThat(results.first().why.any { it.contains("behavioral") }).isTrue()
        }

    @Test
    fun `the lexical leg alone can produce results (semantic empty)`() =
        runTest {
            memoriesById["m5"] = memory("m5", "carol")
            neighbors = emptyList()
            lexicalHits = listOf("m5")

            val results = search.search("recipe")

            assertThat(results.map { it.memory.id.value }).containsExactly("m5")
            assertThat(results.first().why.any { it.contains("lexical") }).isTrue()
        }

    @Test
    fun `an id with no backing memory row is dropped, not crashed`() =
        runTest {
            memoriesById["m1"] = memory("m1", "alice")
            neighbors = listOf(Neighbor(MemoryId("m1"), 0.8f))
            lexicalHits = listOf("ghost") // no backing row

            val results = search.search("anything")

            assertThat(results.map { it.memory.id.value }).containsExactly("m1")
        }

    @Test
    fun `a blank query returns empty without touching any leg`() =
        runTest {
            neighbors = listOf(Neighbor(MemoryId("m1"), 1f))
            lexicalHits = listOf("m1")
            behavioralHits = listOf("m1")
            memoriesById["m1"] = memory("m1", "alice")

            assertThat(search.search("   ")).isEmpty()
        }

    @Test
    fun `zero-similarity and attention alone cannot fill an unmatched search`() =
        runTest {
            memoriesById["m1"] = memory("m1", "alice")
            neighbors = listOf(Neighbor(MemoryId("m1"), 0f))
            behavioralHits = listOf("m1")

            assertThat(search.search("quantum chromodynamics")).isEmpty()
        }

    @Test
    fun `attention boosts matched memories without introducing unrelated ones`() =
        runTest {
            memoriesById["m1"] = memory("m1", "alice")
            memoriesById["m2"] = memory("m2", "bob")
            lexicalHits = listOf("m1")
            behavioralHits = listOf("m2", "m1")

            val results = search.search("pasta")

            assertThat(results.map { it.memory.id.value }).containsExactly("m1")
            assertThat(results.single().why.any { it.contains("behavioral") }).isTrue()
        }

    @Test
    fun `negative and non-finite semantic similarities are not matches`() =
        runTest {
            memoriesById["m1"] = memory("m1", "alice")
            neighbors = listOf(-0.2f, Float.NaN, Float.POSITIVE_INFINITY).map { Neighbor(MemoryId("m1"), it) }

            assertThat(search.search("pasta")).isEmpty()
        }

    @Test
    fun `a semantic-index failure degrades to the other legs, never throws`() =
        runTest {
            queryFails = true
            memoriesById["m1"] = memory("m1", "alice")
            lexicalHits = listOf("m1") // lexical still works when the vector leg fails

            val results = search.search("pasta")

            assertThat(results.map { it.memory.id.value }).containsExactly("m1")
        }
}
