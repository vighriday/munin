package app.munin.extractor.tier2

import app.munin.core.common.AppResult
import app.munin.core.common.MuninLogger
import app.munin.core.common.asSuccess
import app.munin.core.ml.LlmBudget
import app.munin.core.ml.LlmResult
import app.munin.core.ml.LlmService
import app.munin.core.ml.internal.DeterministicLlmService
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.vault.MemoryRepository
import app.munin.vault.WatchSpanRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

/**
 * Proves the Tier-2 stage is REAL, not the former no-op: it finds the Memory Object a span produced
 * and upgrades its summary through the LLM ladder. Uses the deterministic LLM rung (proven) — the
 * generative Gemma path is device-proof-pending. Pure, fakes only.
 */
class Tier2UpgraderTest {
    private val at = Instant.parse("2026-07-13T00:00:00Z")
    private val store = mutableMapOf<String, MemoryObject>()
    private var span: WatchSpan? = null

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
            ): AppResult<Unit> {
                store[memory.id.value] = memory
                return Unit.asSuccess()
            }

            override suspend fun delete(id: MemoryId): AppResult<Unit> {
                store.remove(id.value)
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

    private fun upgrader(llm: LlmService = DeterministicLlmService()) =
        Tier2Upgrader(
            watchSpans,
            memories,
            llm,
            app.munin.extractor.classify.KeywordSensitivityClassifier(),
            noopLogger,
        )

    private fun seed(
        memId: String,
        onScreen: String?,
    ) {
        store[memId] =
            MemoryObject(id = MemoryId(memId), sourceApp = SourceApp.INSTAGRAM_REELS, capturedAt = at)
                .let { m ->
                    if (onScreen == null) {
                        m
                    } else {
                        m.copy(onScreenText = persisted(onScreen))
                    }
                }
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
                captionText = "Three quick pasta tips. Boil salted water first. Reserve pasta water.",
                attention =
                    app.munin.core.model.AttentionSignals(
                        dwellBucket = app.munin.core.model.DwellBucket.ENGAGED,
                        wasReplayed = false,
                        interacted = false,
                        deviceStillness = 1f,
                        exitVelocity = 0f,
                        score = 0.5f,
                    ),
                memoryId = MemoryId(memId),
            )
    }

    private fun persisted(value: String) =
        app.munin.core.model.Asserted(
            value = value,
            confidence = app.munin.core.model.Confidence(0.7f),
            signalState = app.munin.core.model.SignalState.OK,
            provenance =
                app.munin.core.model.Provenance(
                    app.munin.core.model.Modality.CAPTION,
                    null,
                    app.munin.core.model.RunnerTier.ON_DEVICE_HIGH,
                    null,
                    "v@1",
                    at,
                ),
        )

    @Test
    fun `upgrades the summary of the memory the span produced`() =
        runTest {
            seed("mem-1", onScreen = null)

            val outcome = upgrader().upgrade("span-1")

            assertThat(outcome).isEqualTo(Tier2Upgrader.Outcome.UPGRADED)
            val summary = store["mem-1"]!!.summary!!
            assertThat(summary.value).isNotEmpty()
            // The upgraded summary provenance records the rung that ACTUALLY ran — the deterministic
            // extractive rung here — honestly, not a hardcoded high-tier claim.
            assertThat(summary.provenance.modelId).isEqualTo("deterministic-extractive@1")
            assertThat(summary.provenance.runnerTier).isEqualTo(app.munin.core.model.RunnerTier.ON_DEVICE_LOW)
        }

    @Test
    fun `tier-2 reclassifying EXCLUDED purges the memory instead of storing it`() =
        runTest {
            // Realtime saw only a benign caption (NONE). The transcript surfaced by tier-2 reveals minor
            // content → EXCLUDED. The fail-closed contract requires PURGE, not store-then-read-suppress.
            seed("mem-x", onScreen = null)
            store["mem-x"] =
                store["mem-x"]!!.copy(
                    sensitivity = app.munin.core.model.SensitivityCategory.NONE,
                    transcript = persisted("in this video I show my daughter's kindergarten recital"),
                )
            val llm =
                object : LlmService {
                    override val isAvailable = true

                    override suspend fun generate(
                        prompt: String,
                        budget: LlmBudget,
                    ) = LlmResult("my daughter's kindergarten recital", 0.8f)
                }

            val outcome = upgrader(llm).upgrade("span-1")

            assertThat(outcome).isEqualTo(Tier2Upgrader.Outcome.EXCLUDED_PURGED)
            // Not stored-then-suppressed — actually gone from the vault.
            assertThat(store["mem-x"]).isNull()
        }

    @Test
    fun `a span with no linked memory yields NO_MEMORY`() =
        runTest {
            span =
                WatchSpan(
                    id = WatchSpanId("span-2"),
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
                    attention =
                        app.munin.core.model.AttentionSignals(
                            app.munin.core.model.DwellBucket.SKIPPED,
                            false,
                            false,
                            1f,
                            0f,
                            0f,
                        ),
                    memoryId = null,
                )

            assertThat(upgrader().upgrade("span-2")).isEqualTo(Tier2Upgrader.Outcome.NO_MEMORY)
        }

    @Test
    fun `an unavailable LLM engine yields LLM_UNAVAILABLE`() =
        runTest {
            seed("mem-3", onScreen = "buy now")
            val downLlm =
                object : LlmService {
                    override val isAvailable = false

                    override suspend fun generate(
                        prompt: String,
                        budget: LlmBudget,
                    ) = LlmResult("", 0f)
                }

            assertThat(upgrader(downLlm).upgrade("span-1")).isEqualTo(Tier2Upgrader.Outcome.LLM_UNAVAILABLE)
        }

    @Test
    fun `tier-2 re-classifies sensitivity over the transcript and escalates`() =
        runTest {
            // Memory starts NONE (realtime saw only a benign caption). Its transcript — surfaced by
            // tier-2 — contains health content. Re-classification must ESCALATE it to HEALTH.
            seed("mem-h", onScreen = null)
            store["mem-h"] =
                store["mem-h"]!!.copy(
                    sensitivity = app.munin.core.model.SensitivityCategory.NONE,
                    transcript = persisted("in this video I explain my chronic illness and prescription routine"),
                )
            // An LLM whose grounded summary reflects the (sensitive) evidence.
            val llm =
                object : LlmService {
                    override val isAvailable = true

                    override suspend fun generate(
                        prompt: String,
                        budget: LlmBudget,
                    ) = LlmResult("chronic illness and prescription routine", 0.8f)
                }

            val outcome = upgrader(llm).upgrade("span-1")

            assertThat(outcome).isEqualTo(Tier2Upgrader.Outcome.UPGRADED)
            assertThat(store["mem-h"]!!.sensitivity).isEqualTo(app.munin.core.model.SensitivityCategory.HEALTH)
        }

    @Test
    fun `tier-2 never downgrades an already-sensitive memory`() =
        runTest {
            // Realtime already flagged FINANCIAL; a benign transcript must NOT lower it.
            seed("mem-f", onScreen = null)
            store["mem-f"] =
                store["mem-f"]!!.copy(sensitivity = app.munin.core.model.SensitivityCategory.FINANCIAL)

            upgrader().upgrade("span-1")

            assertThat(store["mem-f"]!!.sensitivity).isEqualTo(app.munin.core.model.SensitivityCategory.FINANCIAL)
        }

    @Test
    fun `a cancelled coroutine propagates, not swallowed as ERROR`() =
        runTest {
            seed("mem-c", onScreen = null)
            val cancelling =
                object : LlmService {
                    override val isAvailable = true

                    override suspend fun generate(
                        prompt: String,
                        budget: LlmBudget,
                    ): LlmResult = throw kotlinx.coroutines.CancellationException("worker cancelled")
                }

            var threw = false
            try {
                upgrader(cancelling).upgrade("span-1")
            } catch (e: kotlinx.coroutines.CancellationException) {
                threw = true
            }
            assertThat(threw).isTrue()
        }

    @Test
    fun `an ungrounded generative summary is dropped, not persisted`() =
        runTest {
            seed("mem-1", onScreen = null)
            val priorSummary = store["mem-1"]!!.summary?.value
            // A generative rung that hallucinates content absent from the evidence.
            val hallucinating =
                object : LlmService {
                    override val isAvailable = true

                    override suspend fun generate(
                        prompt: String,
                        budget: LlmBudget,
                    ) = LlmResult("The stock market crashed and aliens landed in Antarctica today.", 0.9f)
                }

            val outcome = upgrader(hallucinating).upgrade("span-1")

            assertThat(outcome).isEqualTo(Tier2Upgrader.Outcome.UNGROUNDED)
            // The prior summary is untouched — the hallucination was never asserted as fact.
            assertThat(store["mem-1"]!!.summary?.value).isEqualTo(priorSummary)
        }
}
