package app.munin.feature.home

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.model.Card
import app.munin.core.model.CreatorPage
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.TopicPage
import app.munin.vault.CatchUpProgress
import app.munin.vault.CatchUpStatus
import app.munin.vault.KnowledgeRepository
import app.munin.vault.MemoryRepository
import app.munin.vault.QuizFact
import app.munin.vault.VaultCheck
import app.munin.vault.VaultHealth
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    @After fun tearDown() = Dispatchers.resetMain()

    private val clock =
        object : MuninClock {
            override fun now(): Instant = Instant.parse("2026-07-20T12:00:00Z")
        }
    private val dispatchers =
        object : app.munin.core.common.DispatcherProvider {
            override val io = kotlinx.coroutines.Dispatchers.Unconfined
            override val default = kotlinx.coroutines.Dispatchers.Unconfined
            override val main = kotlinx.coroutines.Dispatchers.Unconfined
        }

    private class FakeMemory(
        private val todayCount: Int,
        private val gatedRecent: List<MemoryObject> = emptyList(),
    ) : MemoryRepository {
        override fun observeRecent(limit: Int): Flow<List<MemoryObject>> =
            flowOf(emptyList()) // ungated stream — Home must NOT use this

        override fun observeRecentNonSensitive(limit: Int): Flow<List<MemoryObject>> = flowOf(gatedRecent.take(limit))

        override fun observeCount(): Flow<Int> = flowOf(0)

        override suspend fun countCapturedBetween(
            fromMs: Long,
            toMs: Long,
        ): Int = todayCount

        override suspend fun getById(id: MemoryId): MemoryObject? = null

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

    private class FakeKnowledge(private val topics: List<String>) : KnowledgeRepository {
        override suspend fun card(memoryId: MemoryId): Card? = null

        override suspend fun redactField(
            memoryId: MemoryId,
            fieldKey: String,
            valueText: String,
        ) = Unit

        override suspend fun restoreRedactedFields(memoryId: MemoryId) = Unit

        override suspend fun redactedFieldCount(memoryId: MemoryId): Int = 0

        override suspend fun creatorPage(handle: String): CreatorPage =
            CreatorPage(
                handle,
                null,
                0,
                emptyList(),
                emptyList(),
            )

        override suspend fun topicPage(topic: String): TopicPage =
            TopicPage(
                topic,
                0,
                emptyList(),
                emptyList(),
                emptyList(),
            )

        override suspend fun observeCreators(limit: Int): List<String> = emptyList()

        override suspend fun observeTopics(limit: Int): List<String> = topics

        override suspend fun highConfidenceFacts(limit: Int): List<QuizFact> = emptyList()

        override suspend fun recentCards(limit: Int): List<Card> = emptyList()
    }

    @Test
    fun `briefing populates today count, top topics and an honest insight`() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val vm =
                HomeViewModel(
                    FakeMemory(todayCount = 7),
                    FakeKnowledge(listOf("cooking", "finance")),
                    clock,
                    dispatchers,
                    FakeVaultHealth(),
                    IdleCatchUp,
                )
            // Collect into a list; the briefing is a cold flow in the graph, so the LAST emission carries it.
            val states = mutableListOf<HomeUiState>()
            val job = launch { vm.uiState.collect { states += it } }
            testScheduler.advanceUntilIdle()
            val state = states.last()
            assertThat(state.todayCount).isEqualTo(7)
            assertThat(state.topTopics).containsExactly("cooking", "finance").inOrder()
            assertThat(state.mirrorInsight).contains("7 reels today")
            job.cancel()
        }

    @Test
    fun `recent list comes from the sensitivity-gated stream, not the raw one`() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            // The gated stream returns exactly one benign memory; the raw observeRecent (which the VM
            // must NOT read) returns empty. If the VM used the wrong stream, recent would be empty.
            val benign =
                MemoryObject(
                    id = MemoryId.new(),
                    sourceApp = app.munin.core.model.SourceApp.INSTAGRAM_REELS,
                    capturedAt = Instant.parse("2026-07-20T11:00:00Z"),
                    summary =
                        app.munin.core.model.Asserted(
                            value = "creamy cacio e pepe pasta",
                            confidence = app.munin.core.model.Confidence(0.8f),
                            signalState = app.munin.core.model.SignalState.OK,
                            provenance =
                                app.munin.core.model.Provenance(
                                    modality = app.munin.core.model.Modality.CAPTION,
                                    modelId = null,
                                    runnerTier = app.munin.core.model.RunnerTier.ON_DEVICE_HIGH,
                                    evidenceSpan = null,
                                    extractorVersion = "test",
                                    capturedAt = Instant.parse("2026-07-20T11:00:00Z"),
                                ),
                        ),
                )
            val vm =
                HomeViewModel(
                    FakeMemory(todayCount = 1, gatedRecent = listOf(benign)),
                    FakeKnowledge(emptyList()),
                    clock,
                    dispatchers,
                    FakeVaultHealth(),
                    IdleCatchUp,
                )
            val states = mutableListOf<HomeUiState>()
            val job = launch { vm.uiState.collect { states += it } }
            testScheduler.advanceUntilIdle()
            assertThat(states.last().recent.map { it.title }).containsExactly("creamy cacio e pepe pasta")
            job.cancel()
        }

    @Test
    fun `no watches today yields no fabricated insight`() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val vm =
                HomeViewModel(
                    FakeMemory(todayCount = 0),
                    FakeKnowledge(emptyList()),
                    clock,
                    dispatchers,
                    FakeVaultHealth(),
                    IdleCatchUp,
                )
            val states = mutableListOf<HomeUiState>()
            val job = launch { vm.uiState.collect { states += it } }
            testScheduler.advanceUntilIdle()
            assertThat(states.last().mirrorInsight).isNull()
            job.cancel()
        }

    @Test
    fun `a fresh vault shows the notice once until it is acknowledged`() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val health = FakeVaultHealth(fresh = true)
            val vm =
                HomeViewModel(
                    FakeMemory(todayCount = 0),
                    FakeKnowledge(emptyList()),
                    clock,
                    dispatchers,
                    health,
                    IdleCatchUp,
                )
            val states = mutableListOf<HomeUiState>()
            val job = launch { vm.uiState.collect { states += it } }
            testScheduler.advanceUntilIdle()
            assertThat(states.last().freshVault).isTrue()

            vm.acknowledgeFreshVault()
            testScheduler.advanceUntilIdle()

            assertThat(states.last().freshVault).isFalse()
            job.cancel()
        }

    private class FakeVaultHealth(
        fresh: Boolean = false,
    ) : VaultHealth {
        private val freshFlow = MutableStateFlow(fresh)

        override suspend fun check(): VaultCheck = VaultCheck.Ready

        override val freshVaultStarted: StateFlow<Boolean> = freshFlow

        override fun acknowledgeFreshVault() {
            freshFlow.value = false
        }
    }
}

private object IdleCatchUp : CatchUpStatus {
    override val progress: StateFlow<CatchUpProgress> = MutableStateFlow(CatchUpProgress())
}
