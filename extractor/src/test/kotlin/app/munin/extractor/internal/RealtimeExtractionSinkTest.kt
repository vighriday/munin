package app.munin.extractor.internal

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninError
import app.munin.core.common.MuninLogger
import app.munin.core.common.asSuccess
import app.munin.core.model.AttentionSignals
import app.munin.core.model.DwellBucket
import app.munin.core.model.EdgeType
import app.munin.core.model.GraphEdge
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.extractor.classify.KeywordSensitivityClassifier
import app.munin.extractor.guard.HallucinationGuard
import app.munin.extractor.stage.CaptionParser
import app.munin.extractor.typed.ContentTypeClassifier
import app.munin.observability.testing.RecordingTelemetryBus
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
 * Proves the seam that makes the product's identity object EXIST: a closed [WatchSpan] is turned
 * into a persisted Memory Object, deterministically (idempotent) and without throwing. Uses the
 * REAL [ExtractorImpl] so the span→CaptureEvent→MemoryObject mapping is genuinely exercised, with
 * in-memory fakes for the Vault repositories.
 */
class RealtimeExtractionSinkTest {
    private val clock =
        object : MuninClock {
            override fun now(): Instant = Instant.parse("2026-07-13T00:00:00Z")
        }

    private val savedMemories = mutableListOf<MemoryObject>()
    private val links = mutableMapOf<String, String>()
    private val indexed = mutableMapOf<String, String>() // memoryId -> text embedded
    private val graphEdges = mutableListOf<GraphEdge>()
    private val graphNodes = mutableListOf<app.munin.core.model.GraphNode>()
    private var saveFailure: Throwable? = null

    private val graphRepo =
        object : GraphRepository {
            override suspend fun addEdge(edge: GraphEdge) {
                // Idempotent upsert by edge id (mirrors the Room REPLACE).
                graphEdges.removeAll { it.id == edge.id }
                graphEdges += edge
            }

            override suspend fun addNode(node: app.munin.core.model.GraphNode) {
                // Idempotent upsert by node id (mirrors the Room REPLACE).
                graphNodes.removeAll { it.id == node.id }
                graphNodes += node
            }

            override suspend fun relatedMemories(
                memoryId: MemoryId,
                limit: Int,
            ): List<MemoryId> = emptyList()

            override suspend fun nodesOfKind(
                kind: app.munin.core.model.NodeKind,
                limit: Int,
            ): List<app.munin.core.model.GraphNode> = graphNodes.filter { it.kind == kind }.take(limit)

            override suspend fun edgeCount(): Long = graphEdges.size.toLong()

            override suspend fun nodeCount(): Long = graphNodes.size.toLong()
        }

    private val vectorIndex =
        object : VectorIndex {
            override suspend fun index(
                id: MemoryId,
                text: String,
            ): AppResult<Unit> {
                indexed[id.value] = text
                return Unit.asSuccess()
            }

            override suspend fun query(
                text: String,
                k: Int,
            ): AppResult<List<Neighbor>> = AppResult.Success(emptyList())

            override suspend fun remove(id: MemoryId): AppResult<Unit> {
                indexed.remove(id.value)
                return Unit.asSuccess()
            }

            override suspend fun size(): Long = indexed.size.toLong()
        }

    private val memoryRepo =
        object : MemoryRepository {
            override fun observeRecent(limit: Int): Flow<List<MemoryObject>> = flowOf(savedMemories.toList())

            override fun observeRecentNonSensitive(limit: Int): Flow<List<MemoryObject>> =
                flowOf(
                    savedMemories.toList(),
                )

            override fun observeCount(): Flow<Int> = flowOf(savedMemories.size)

            override suspend fun countCapturedBetween(
                fromMs: Long,
                toMs: Long,
            ): Int = savedMemories.count { it.capturedAt.toEpochMilli() in fromMs until toMs }

            override suspend fun getById(id: MemoryId): MemoryObject? = savedMemories.firstOrNull { it.id == id }

            override suspend fun findByContentFingerprint(fingerprint: String): MemoryObject? =
                savedMemories.firstOrNull { it.contentFingerprint == fingerprint }

            override suspend fun searchLexical(
                query: String,
                limit: Int,
            ): List<MemoryId> = emptyList()

            override suspend fun incrementWatchCount(id: MemoryId): AppResult<Unit> {
                val idx = savedMemories.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    savedMemories[idx] = savedMemories[idx].copy(watchCount = savedMemories[idx].watchCount + 1)
                }
                return Unit.asSuccess()
            }

            override suspend fun save(memory: MemoryObject): AppResult<Unit> {
                // Upsert semantics: replace an existing row with the same id (idempotency).
                savedMemories.removeAll { it.id == memory.id }
                savedMemories += memory
                return Unit.asSuccess()
            }

            override suspend fun saveWithSpanLink(
                memory: MemoryObject,
                spanId: String,
            ): AppResult<Unit> {
                saveFailure?.let { return AppResult.Failure(MuninError.Storage("save failed", it)) }
                savedMemories.removeAll { it.id == memory.id }
                savedMemories += memory
                links[spanId] = memory.id.value // the atomic save records the link
                return Unit.asSuccess()
            }

            override suspend fun delete(id: MemoryId): AppResult<Unit> {
                savedMemories.removeAll { it.id == id }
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

            override suspend fun topByAttention(limit: Int): List<String> = emptyList()

            override suspend fun linkToMemory(
                spanId: WatchSpanId,
                memoryId: String,
            ): AppResult<Unit> {
                links[spanId.value] = memoryId
                return Unit.asSuccess()
            }
        }

    private val noopLogger =
        object : MuninLogger {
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

    private fun sink() =
        RealtimeExtractionSinkImpl(
            extractor =
                ExtractorImpl(
                    classifier = ContentTypeClassifier(),
                    captionParser = CaptionParser(),
                    guard = HallucinationGuard(),
                    typedExtractors = emptySet(),
                    clock = clock,
                    telemetry = RecordingTelemetryBus(),
                    sensitivityClassifier = KeywordSensitivityClassifier(),
                ),
            memories = memoryRepo,
            watchSpans = watchSpanRepo,
            vectorIndex = vectorIndex,
            graph = graphRepo,
            cardFieldWriter =
                CardFieldWriter(
                    object : app.munin.vault.CardWriter {
                        override suspend fun write(
                            memoryId: app.munin.core.model.MemoryId,
                            fields: List<app.munin.vault.CardFieldRecord>,
                        ) = Unit
                    },
                ),
            sensitivityClassifier = KeywordSensitivityClassifier(),
            logger = noopLogger,
        )

    private fun span(id: String = "span-1") =
        WatchSpan(
            id = WatchSpanId(id),
            sessionId = SessionId("sess-1"),
            sourceApp = SourceApp.INSTAGRAM_REELS,
            enterAt = Instant.parse("2026-07-13T00:00:00Z"),
            exitAt = Instant.parse("2026-07-13T00:00:05Z"),
            dwellMs = 5_000,
            loopCount = 1,
            wasReplayed = true,
            interacted = false,
            interactions = emptySet(),
            exitVelocity = 0f,
            contentHash = "hash-1",
            creatorHandle = "sample.creator",
            captionText = "3 ingredient pasta #recipe",
            isAd = false,
            attention =
                AttentionSignals(
                    dwellBucket = DwellBucket.ENGAGED,
                    wasReplayed = true,
                    interacted = false,
                    deviceStillness = 0.5f,
                    exitVelocity = 0f,
                    score = 0.6f,
                ),
        )

    @Test
    fun `a closed span persists exactly one Memory Object with the span's creator + caption`() =
        runTest {
            sink().onSpanClosed(span())

            assertThat(savedMemories).hasSize(1)
            val memory = savedMemories.single()
            assertThat(memory.sourceApp).isEqualTo(SourceApp.INSTAGRAM_REELS)
            assertThat(memory.creator?.handle).isEqualTo("sample.creator")
            // The deterministic summary is the first caption line (grounded by the guard).
            assertThat(memory.summary?.value).isEqualTo("3 ingredient pasta #recipe")
            // The span is back-linked to the Memory Object it produced.
            assertThat(links["span-1"]).isEqualTo(memory.id.value)
            // The memory's text was handed to the vector index (semantic search path exercised).
            assertThat(indexed[memory.id.value]).contains("sample.creator")
            assertThat(indexed[memory.id.value]).contains("pasta")
        }

    @Test
    fun `re-ingesting the same span is idempotent — one Memory Object, fingerprint-keyed id`() =
        runTest {
            val s = span()
            sink().onSpanClosed(s)
            val firstId = savedMemories.single().id

            sink().onSpanClosed(s) // same span again (e.g. a duplicate close / retry)

            assertThat(savedMemories).hasSize(1)
            assertThat(savedMemories.single().id).isEqualTo(firstId)
            // Dedup: the canonical id is derived from the content fingerprint, not the span id.
            assertThat(savedMemories.single().id).isEqualTo(MemoryId("mem-fp-hash-1"))
        }

    @Test
    fun `rewatching the same content collapses to one Memory Object and bumps watch count`() =
        runTest {
            // Two DIFFERENT spans (different ids) over the SAME content (same contentHash) — a rewatch.
            sink().onSpanClosed(span("span-1")) // contentHash defaults to "hash-1"
            sink().onSpanClosed(span("span-2")) // same content, watched again

            // One canonical Memory Object, not a duplicate per watch.
            assertThat(savedMemories).hasSize(1)
            val memory = savedMemories.single()
            assertThat(memory.id).isEqualTo(MemoryId("mem-fp-hash-1"))
            assertThat(memory.watchCount).isEqualTo(2) // both watches counted
            // Both spans back-link to the same canonical object.
            assertThat(links["span-1"]).isEqualTo(memory.id.value)
            assertThat(links["span-2"]).isEqualTo(memory.id.value)
        }

    @Test
    fun `distinct content produces distinct Memory Objects`() =
        runTest {
            sink().onSpanClosed(span("span-1").copy(contentHash = "hash-A"))
            sink().onSpanClosed(span("span-2").copy(contentHash = "hash-B"))

            assertThat(savedMemories).hasSize(2)
            assertThat(savedMemories.map { it.id.value })
                .containsExactly("mem-fp-hash-A", "mem-fp-hash-B")
        }

    @Test
    fun `a span with no content hash falls back to a span-derived id`() =
        runTest {
            sink().onSpanClosed(span("span-9").copy(contentHash = null))

            assertThat(savedMemories).hasSize(1)
            assertThat(savedMemories.single().id).isEqualTo(MemoryId("mem-span-9"))
        }

    @Test
    fun `persisting a memory writes its Memory Graph edges (graph exists at runtime)`() =
        runTest {
            sink().onSpanClosed(span()) // creator sample.creator, session sess-1, contentHash hash-1

            val memId = savedMemories.single().id.value
            // The graph is no longer schema-only: creator + session + content edges are written.
            assertThat(graphEdges).isNotEmpty()
            assertThat(graphEdges.map { it.type })
                .containsAtLeast(EdgeType.CREATED_BY, EdgeType.PART_OF_SESSION, EdgeType.SAME_CONTENT_AS)
            assertThat(graphEdges.any { it.fromNodeId == memId && it.type == EdgeType.CREATED_BY }).isTrue()
        }

    @Test
    fun `graph edges are idempotent across re-ingest`() =
        runTest {
            val s = span()
            sink().onSpanClosed(s)
            val afterFirst = graphEdges.size
            sink().onSpanClosed(s) // same content again

            // Deterministic edge ids ⇒ re-ingest REPLACEs, never duplicates.
            assertThat(graphEdges).hasSize(afterFirst)
        }
}
