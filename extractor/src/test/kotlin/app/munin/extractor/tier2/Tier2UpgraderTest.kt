package app.munin.extractor.tier2

import app.munin.core.ai.inference.CardDraft
import app.munin.core.ai.inference.DeviceStateProvider
import app.munin.core.ai.inference.InferenceOutcome
import app.munin.core.ai.inference.InferenceReceipt
import app.munin.core.ai.inference.InferenceRequest
import app.munin.core.ai.inference.InferenceRunner
import app.munin.core.ai.inference.ReelSummary
import app.munin.core.common.AppResult
import app.munin.core.common.MuninLogger
import app.munin.core.common.asSuccess
import app.munin.core.model.Asserted
import app.munin.core.model.AttentionSignals
import app.munin.core.model.CardKind
import app.munin.core.model.Confidence
import app.munin.core.model.DwellBucket
import app.munin.core.model.GraphEdge
import app.munin.core.model.GraphNode
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.Modality
import app.munin.core.model.NodeKind
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SensitivityCategory
import app.munin.core.model.SessionId
import app.munin.core.model.SignalState
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.core.routing.AiEngine
import app.munin.core.routing.AiTask
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.DeviceState
import app.munin.core.routing.EngineAvailability
import app.munin.core.routing.PayloadForm
import app.munin.core.routing.ReasonCode
import app.munin.core.routing.Route
import app.munin.core.routing.RouteDecision
import app.munin.extractor.classify.KeywordSensitivityClassifier
import app.munin.extractor.internal.CardFieldWriter
import app.munin.vault.CardFieldRecord
import app.munin.vault.CardWriter
import app.munin.vault.GraphRepository
import app.munin.vault.MemoryRepository
import app.munin.vault.Neighbor
import app.munin.vault.VectorIndex
import app.munin.vault.WatchSpanRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

/**
 * Tier-2 runs through hybrid inference: summaries and cards come back with the engine that made them,
 * card values are scored against the creator's words, the memory is re-embedded and its graph refreshed,
 * and anything that must wait changes nothing.
 */
class Tier2UpgraderTest {
    private val at = Instant.parse("2026-07-13T00:00:00Z")
    private val store = mutableMapOf<String, MemoryObject>()
    private val runner = FakeRunner()
    private val device = FakeDevice()
    private val cards = mutableListOf<List<CardFieldRecord>>()
    private val indexed = mutableMapOf<String, String>()
    private val nodes = mutableListOf<GraphNode>()
    private var span: WatchSpan? = null

    @Test
    fun `a model upgrade stores the summary and card with the engine that made them`() =
        runTest {
            seed()

            val outcome = upgrader().upgrade("span-1")

            assertThat(outcome).isEqualTo(Tier2Upgrader.Outcome.UPGRADED)
            val summary = store.getValue("mem-1").summary!!
            assertThat(summary.value).isEqualTo(runner.summary.summary)
            assertThat(summary.confidence.value).isEqualTo(0.75f)
            assertThat(summary.provenance.runnerTier).isEqualTo(RunnerTier.ON_DEVICE_HIGH)
            assertThat(summary.provenance.modelId).isEqualTo("gemini-nano-test")
            assertThat(summary.provenance.routingReasons).containsExactly("ON_DEVICE_PREFERRED")
            assertThat(store.getValue("mem-1").topic?.value).isEqualTo("pasta")
            assertThat(runner.ran).containsExactly(AiTask.REEL_SUMMARY, AiTask.CARD_EXTRACT).inOrder()
        }

    @Test
    fun `card values found verbatim score high, grounded ones medium, and the rest are dropped`() =
        runTest {
            seed()

            upgrader().upgrade("span-1")

            val rows = cards.single().associate { it.valueText to it }
            assertThat(rows.getValue("pasta tips").confidence).isEqualTo(0.90f)
            assertThat(rows.getValue("pasta tips").fieldKey).isEqualTo("name")
            assertThat(rows.getValue("Boil salted water first").confidence).isEqualTo(0.90f)
            assertThat(rows.getValue("Reserve the pasta water").confidence).isEqualTo(0.75f)
            assertThat(rows).doesNotContainKey("Use a wok")
            assertThat(rows.values.map { it.cardKind }.toSet()).containsExactly("TUTORIAL")
            assertThat(rows.values.map { it.runnerTier }.toSet()).containsExactly(RunnerTier.ON_DEVICE_HIGH)
            assertThat(rows.values.map { it.modelId }.toSet()).containsExactly("gemini-nano-test")
            assertThat(rows.values.flatMap { it.routingReasons }.toSet()).containsExactly("ON_DEVICE_PREFERRED")
        }

    @Test
    fun `an upgrade re-embeds the memory and refreshes its graph node`() =
        runTest {
            seed()

            upgrader().upgrade("span-1")

            assertThat(indexed.getValue("mem-1")).contains(runner.summary.summary)
            val memoryNode = nodes.single { it.kind == NodeKind.MEMORY }
            assertThat(memoryNode.label).isEqualTo("pasta")
            assertThat(nodes.map { it.kind }).contains(NodeKind.TOPIC)
        }

    @Test
    fun `a cloud answer is recorded as the cloud`() =
        runTest {
            seed()
            runner.engine = AiEngine.CLOUD
            runner.modelId = "gemini-cloud-test"

            upgrader().upgrade("span-1")

            val provenance = store.getValue("mem-1").summary!!.provenance
            assertThat(provenance.runnerTier).isEqualTo(RunnerTier.CLOUD_OPTIN)
            assertThat(provenance.modelId).isEqualTo("gemini-cloud-test")
        }

    @Test
    fun `an on-device answer with no reported engine names no model`() =
        runTest {
            seed()
            runner.engine = null
            runner.modelId = "gemini-nano-test"

            upgrader().upgrade("span-1")

            val provenance = store.getValue("mem-1").summary!!.provenance
            assertThat(provenance.runnerTier).isEqualTo(RunnerTier.ON_DEVICE_HIGH)
            assertThat(provenance.modelId).isNull()
        }

    @Test
    fun `with no model the rules summarize and the tier-1 card stays`() =
        runTest {
            seed()
            runner.mode = Mode.RULES

            val outcome = upgrader().upgrade("span-1")

            assertThat(outcome).isEqualTo(Tier2Upgrader.Outcome.UPGRADED)
            val summary = store.getValue("mem-1").summary!!
            assertThat(summary.provenance.runnerTier).isEqualTo(RunnerTier.ON_DEVICE_LOW)
            assertThat(summary.provenance.modelId).isEqualTo("rules")
            assertThat(cards).isEmpty()
        }

    @Test
    fun `excluded evidence is purged before any model reads it`() =
        runTest {
            seed(transcript = "in this video I show my daughter's kindergarten recital")

            val outcome = upgrader().upgrade("span-1")

            assertThat(outcome).isEqualTo(Tier2Upgrader.Outcome.EXCLUDED_PURGED)
            assertThat(store["mem-1"]).isNull()
            assertThat(runner.ran).isEmpty()
        }

    @Test
    fun `a refused request purges the memory`() =
        runTest {
            seed()
            runner.mode = Mode.REFUSED

            assertThat(upgrader().upgrade("span-1")).isEqualTo(Tier2Upgrader.Outcome.EXCLUDED_PURGED)
            assertThat(store["mem-1"]).isNull()
        }

    @Test
    fun `a deferred request changes nothing`() =
        runTest {
            seed()
            val before = store.getValue("mem-1")
            runner.mode = Mode.DEFERRED

            assertThat(upgrader().upgrade("span-1")).isEqualTo(Tier2Upgrader.Outcome.DEFERRED)
            assertThat(store.getValue("mem-1")).isEqualTo(before)
            assertThat(cards).isEmpty()
            assertThat(indexed).isEmpty()
        }

    @Test
    fun `in the background Gemma work waits for a charger without running anything`() =
        runTest {
            seed()
            val before = store.getValue("mem-1")
            device.state = device.state.copy(foreground = false, gemma = EngineAvailability.READY)

            val outcome = upgrader().upgrade("span-1", charging = false)

            assertThat(outcome).isEqualTo(Tier2Upgrader.Outcome.WAITING_FOR_CHARGING)
            assertThat(runner.ran).isEmpty()
            assertThat(store.getValue("mem-1")).isEqualTo(before)
        }

    @Test
    fun `cloud-only work runs in the background without a charger`() =
        runTest {
            seed()
            device.state = device.state.copy(foreground = false, gemma = EngineAvailability.READY)
            runner.route = Route.ONLY_IN_CLOUD
            runner.engine = AiEngine.CLOUD

            assertThat(upgrader().upgrade("span-1", charging = false)).isEqualTo(Tier2Upgrader.Outcome.UPGRADED)
        }

    @Test
    fun `a memory deleted during inference is not brought back`() =
        runTest {
            seed()
            runner.onRun = { store.remove("mem-1") }

            assertThat(upgrader().upgrade("span-1")).isEqualTo(Tier2Upgrader.Outcome.NO_MEMORY)
            assertThat(store["mem-1"]).isNull()
            assertThat(cards).isEmpty()
        }

    @Test
    fun `a memory a model already upgraded is not asked again`() =
        runTest {
            seed()
            upgrader().upgrade("span-1")
            runner.ran.clear()

            assertThat(upgrader().upgrade("span-1")).isEqualTo(Tier2Upgrader.Outcome.ALREADY_UPGRADED)
            assertThat(runner.ran).isEmpty()
        }

    @Test
    fun `an ungrounded summary keeps the prior one`() =
        runTest {
            seed()
            runner.summary = ReelSummary("Gordon Ramsay cooks 12 lobsters in Paris.", emptyList())
            runner.draft = runner.draft.copy(title = "", steps = emptyList(), items = emptyList())

            assertThat(upgrader().upgrade("span-1")).isEqualTo(Tier2Upgrader.Outcome.UNGROUNDED)
            assertThat(store.getValue("mem-1").summary).isNull()
        }

    @Test
    fun `transcript evidence escalates sensitivity and never lowers it`() =
        runTest {
            seed(transcript = "in this video I explain my chronic illness and prescription routine")

            upgrader().upgrade("span-1")

            assertThat(store.getValue("mem-1").sensitivity).isEqualTo(SensitivityCategory.HEALTH)
        }

    @Test
    fun `a cancelled coroutine propagates instead of becoming ERROR`() {
        seed()
        runner.onRun = { throw CancellationException("stopped") }
        assertThrows(CancellationException::class.java) {
            kotlinx.coroutines.runBlocking { upgrader().upgrade("span-1") }
        }
    }

    @Test
    fun `a span with no linked memory yields NO_MEMORY`() =
        runTest {
            assertThat(upgrader().upgrade("span-unknown")).isEqualTo(Tier2Upgrader.Outcome.NO_MEMORY)
        }

    private fun upgrader() =
        Tier2Upgrader(
            watchSpans = watchSpans,
            memories = memories,
            inference = runner,
            device = device,
            sensitivityClassifier = KeywordSensitivityClassifier(),
            cardFieldWriter = CardFieldWriter(cardWriter),
            vectorIndex = vectorIndex,
            graph = graph,
            logger = SilentLogger,
        )

    private fun seed(transcript: String? = null) {
        store["mem-1"] =
            MemoryObject(
                id = MemoryId("mem-1"),
                sourceApp = SourceApp.INSTAGRAM_REELS,
                capturedAt = at,
                transcript = transcript?.let(::asserted),
            )
        span =
            WatchSpan(
                id = WatchSpanId("span-1"),
                sessionId = SessionId("s1"),
                sourceApp = SourceApp.INSTAGRAM_REELS,
                enterAt = at,
                exitAt = at,
                dwellMs = 1,
                loopCount = 0,
                wasReplayed = false,
                interacted = false,
                interactions = emptySet(),
                exitVelocity = 0f,
                contentHash = null,
                captionText = CAPTION,
                attention = AttentionSignals(DwellBucket.ENGAGED, false, false, 1f, 0f, 0.5f),
                memoryId = MemoryId("mem-1"),
            )
    }

    private fun asserted(value: String) =
        Asserted(
            value = value,
            confidence = Confidence(0.7f),
            signalState = SignalState.OK,
            provenance = Provenance(Modality.CAPTION, null, RunnerTier.ON_DEVICE_LOW, null, "v@1", at),
        )

    private enum class Mode { MODEL, RULES, DEFERRED, REFUSED }

    private class FakeRunner : InferenceRunner {
        var mode = Mode.MODEL
        var route = Route.PREFER_ON_DEVICE
        var engine: AiEngine? = AiEngine.NANO
        var modelId: String? = "gemini-nano-test"
        var onRun: suspend () -> Unit = {}
        val ran = mutableListOf<AiTask>()
        var summary = ReelSummary("Quick pasta tips: boil salted water and reserve pasta water.", listOf("pasta"))
        var draft =
            CardDraft(
                kind = CardKind.TUTORIAL,
                title = "pasta tips",
                ingredients = emptyList(),
                steps = listOf("Boil salted water first", "Reserve the pasta water"),
                items = listOf("Use a wok"),
                places = emptyList(),
                confidence = 1.0,
            )

        override suspend fun <T : Any> run(request: InferenceRequest<T>): InferenceOutcome<T> {
            val task = request.definition.task
            onRun()
            ran += task
            val receipt =
                InferenceReceipt(
                    task = task,
                    route = route,
                    engine = engine,
                    modelId = modelId,
                    inferenceMode = route.name,
                    reasons = listOf(ReasonCode.ON_DEVICE_PREFERRED),
                    latencyMs = 5,
                    estimatedTokens = 10,
                    origin = DataOrigin.CREATOR_TEXT,
                    sentToCloud = engine == AiEngine.CLOUD,
                )

            @Suppress("UNCHECKED_CAST")
            val answer = (if (task == AiTask.REEL_SUMMARY) summary else draft) as T
            return when (mode) {
                Mode.MODEL -> InferenceOutcome.Model(answer, receipt)
                Mode.RULES ->
                    InferenceOutcome.Rules(
                        request.fallback(),
                        receipt.copy(route = Route.RULES, engine = AiEngine.RULES, modelId = "rules"),
                    )
                Mode.DEFERRED -> InferenceOutcome.Deferred(request.fallback(), receipt.copy(route = Route.DEFER))
                Mode.REFUSED -> InferenceOutcome.Refused(receipt.copy(route = Route.REFUSE))
            }
        }

        override suspend fun preview(request: InferenceRequest<*>): RouteDecision =
            RouteDecision(route, PayloadForm.FULL, listOf(ReasonCode.ON_DEVICE_PREFERRED))
    }

    private class FakeDevice : DeviceStateProvider {
        var state =
            DeviceState(
                nano = EngineAvailability.READY,
                gemma = EngineAvailability.ABSENT,
                foreground = true,
                online = true,
                metered = false,
            )

        override suspend fun current(): DeviceState = state
    }

    private val cardWriter =
        object : CardWriter {
            override suspend fun write(
                memoryId: MemoryId,
                fields: List<CardFieldRecord>,
            ) {
                cards += fields
            }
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
            ): AppResult<List<Neighbor>> = emptyList<Neighbor>().asSuccess()

            override suspend fun remove(id: MemoryId): AppResult<Unit> = Unit.asSuccess()

            override suspend fun size(): Long = indexed.size.toLong()
        }

    private val graph =
        object : GraphRepository {
            override suspend fun addEdge(edge: GraphEdge) = Unit

            override suspend fun addNode(node: GraphNode) {
                nodes += node
            }

            override suspend fun relatedMemories(
                memoryId: MemoryId,
                limit: Int,
            ): List<MemoryId> = emptyList()

            override suspend fun nodesOfKind(
                kind: NodeKind,
                limit: Int,
            ): List<GraphNode> = emptyList()

            override suspend fun edgeCount(): Long = 0

            override suspend fun nodeCount(): Long = nodes.size.toLong()
        }

    private val watchSpans =
        object : WatchSpanRepository {
            override suspend fun save(span: WatchSpan): AppResult<Unit> = Unit.asSuccess()

            override suspend fun getById(id: WatchSpanId): WatchSpan? = span?.takeIf { it.id == id }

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
            ): AppResult<Unit> = Unit.asSuccess()
        }

    private val memories =
        object : MemoryRepository {
            override fun observeRecent(limit: Int): Flow<List<MemoryObject>> = flowOf(store.values.toList())

            override fun observeRecentNonSensitive(limit: Int): Flow<List<MemoryObject>> = flowOf(store.values.toList())

            override fun observeCount(): Flow<Int> = flowOf(store.size)

            override suspend fun countCapturedBetween(
                fromMs: Long,
                toMs: Long,
            ): Int = 0

            override suspend fun getById(id: MemoryId): MemoryObject? = store[id.value]

            override suspend fun findByContentFingerprint(fingerprint: String): MemoryObject? = null

            override suspend fun searchLexical(
                query: String,
                limit: Int,
            ): List<MemoryId> = emptyList()

            override suspend fun incrementWatchCount(id: MemoryId): AppResult<Unit> = Unit.asSuccess()

            override suspend fun save(memory: MemoryObject): AppResult<Unit> {
                store[memory.id.value] = memory
                return Unit.asSuccess()
            }

            override suspend fun saveWithSpanLink(
                memory: MemoryObject,
                spanId: String,
            ): AppResult<Unit> = save(memory)

            override suspend fun delete(id: MemoryId): AppResult<Unit> {
                store.remove(id.value)
                return Unit.asSuccess()
            }
        }

    private object SilentLogger : MuninLogger {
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

    private companion object {
        const val CAPTION = "Three quick pasta tips. Boil salted water first. Reserve pasta water."
    }
}
