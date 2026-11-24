package app.munin.feature.reflection.replay

import androidx.lifecycle.SavedStateHandle
import app.munin.core.common.AppResult
import app.munin.core.model.Asserted
import app.munin.core.model.AttentionSignals
import app.munin.core.model.Confidence
import app.munin.core.model.DwellBucket
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SensitivityCategory
import app.munin.core.model.SessionId
import app.munin.core.model.SignalState
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ReplayViewModelTest {
    @After fun tearDown() = Dispatchers.resetMain()

    private val session = SessionId.new()

    private class FakeSpans(private val spans: List<WatchSpan>) : app.munin.vault.WatchSpanRepository {
        override suspend fun forSession(sessionId: SessionId): List<WatchSpan> = spans

        override suspend fun save(span: WatchSpan): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun getById(id: WatchSpanId): WatchSpan? = spans.firstOrNull { it.id == id }

        override fun observeRecent(limit: Int): Flow<List<WatchSpan>> = flowOf(spans)

        override suspend fun recentSnapshot(limit: Int): List<WatchSpan> = spans

        override suspend fun between(
            fromMs: Long,
            toMs: Long,
            limit: Int,
        ): List<WatchSpan> = emptyList()

        override suspend fun topByAttention(limit: Int): List<String> = emptyList()

        override suspend fun linkToMemory(
            spanId: WatchSpanId,
            memoryId: String,
        ): AppResult<Unit> =
            AppResult.Success(
                Unit,
            )
    }

    private class FakeMemories(private val byId: Map<String, MemoryObject>) : app.munin.vault.MemoryRepository {
        override suspend fun getById(id: MemoryId): MemoryObject? = byId[id.value]

        override fun observeRecent(limit: Int): Flow<List<MemoryObject>> = flowOf(emptyList())

        override fun observeRecentNonSensitive(limit: Int): Flow<List<MemoryObject>> = flowOf(emptyList())

        override fun observeCount(): Flow<Int> = flowOf(0)

        override suspend fun countCapturedBetween(
            fromMs: Long,
            toMs: Long,
        ): Int = 0

        override suspend fun findByContentFingerprint(fingerprint: String): MemoryObject? = null

        override suspend fun searchLexical(
            query: String,
            limit: Int,
        ): List<MemoryId> = emptyList()

        override suspend fun incrementWatchCount(id: MemoryId): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun save(memory: MemoryObject): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun saveWithSpanLink(
            memory: MemoryObject,
            spanId: String,
        ): AppResult<Unit> =
            AppResult.Success(
                Unit,
            )

        override suspend fun delete(id: MemoryId): AppResult<Unit> = AppResult.Success(Unit)
    }

    private fun span(
        idHex: String,
        caption: String,
        memoryId: MemoryId?,
    ) = WatchSpan(
        id = WatchSpanId("0198000$idHex-0000-7000-8000-000000000000"),
        sessionId = session,
        sourceApp = SourceApp.INSTAGRAM_REELS,
        enterAt = Instant.EPOCH,
        exitAt = Instant.ofEpochMilli(3_000),
        dwellMs = 3_000,
        loopCount = 0,
        wasReplayed = false,
        interacted = false,
        interactions = emptySet(),
        exitVelocity = 900f,
        contentHash = "h$idHex",
        creatorHandle = "@creator$idHex",
        captionText = caption,
        attention =
            AttentionSignals(
                dwellBucket = DwellBucket.BRIEF,
                wasReplayed = false,
                interacted = false,
                deviceStillness = 0.5f,
                exitVelocity = 900f,
                score = 0.3f,
            ),
        memoryId = memoryId,
    )

    private fun memory(
        id: MemoryId,
        summary: String,
        category: SensitivityCategory,
    ) = MemoryObject(
        id = id,
        sourceApp = SourceApp.INSTAGRAM_REELS,
        capturedAt = Instant.EPOCH,
        sensitivity = category,
        summary =
            Asserted(
                value = summary,
                confidence = Confidence(0.8f),
                signalState = SignalState.OK,
                provenance = Provenance(Modality.CAPTION, null, RunnerTier.ON_DEVICE_HIGH, null, "test", Instant.EPOCH),
            ),
    )

    private fun replay(
        spans: List<WatchSpan>,
        memories: Map<String, MemoryObject>,
    ): ReplayUiState {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val handle = SavedStateHandle(mapOf(ReplayViewModel.ARG_SESSION_ID to session.value))
        val vm = ReplayViewModel(FakeSpans(spans), FakeMemories(memories), handle)
        return vm.uiState.value
    }

    @Test
    fun `sensitive-backed span is dropped from the replay feed`() =
        runTest {
            val healthId = MemoryId.new()
            val benignId = MemoryId.new()
            val spans =
                listOf(
                    span("1", "3-ingredient pasta", benignId),
                    span("2", "how I manage my chronic illness meds", healthId),
                )
            val memories =
                mapOf(
                    benignId.value to memory(benignId, "3-ingredient pasta", SensitivityCategory.NONE),
                    healthId.value to memory(healthId, "chronic illness routine", SensitivityCategory.HEALTH),
                )
            val state = replay(spans, memories)

            // Only the benign page survives; the HEALTH reel's caption + takeaway never render.
            assertThat(state.pages).hasSize(1)
            assertThat(state.pages.first().caption).isEqualTo("3-ingredient pasta")
            assertThat(state.pages.none { it.caption?.contains("chronic illness") == true }).isTrue()
            assertThat(state.pages.none { it.memoryId == healthId.value }).isTrue()
        }

    @Test
    fun `a span with no memory is never replayed, because nothing says its content may show`() =
        runTest {
            val spans = listOf(span("3", "some caption", memoryId = null))
            val state = replay(spans, emptyMap())
            assertThat(state.pages).isEmpty()
        }

    @Test
    fun `a span whose memory no longer exists is never replayed`() =
        runTest {
            val spans = listOf(span("4", "some caption", memoryId = MemoryId("mem-gone")))
            val state = replay(spans, emptyMap())
            assertThat(state.pages).isEmpty()
        }
}
