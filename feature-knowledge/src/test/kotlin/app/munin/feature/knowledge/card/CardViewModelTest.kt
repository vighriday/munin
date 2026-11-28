package app.munin.feature.knowledge.card

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import app.munin.core.common.AppResult
import app.munin.core.common.MuninError
import app.munin.core.model.Asserted
import app.munin.core.model.Card
import app.munin.core.model.CardField
import app.munin.core.model.CardKind
import app.munin.core.model.Confidence
import app.munin.core.model.CreatorPage
import app.munin.core.model.MemoryId
import app.munin.core.model.Modality
import app.munin.core.model.Provenance
import app.munin.core.model.RunnerTier
import app.munin.core.model.SignalState
import app.munin.core.model.SourceApp
import app.munin.core.model.TopicPage
import app.munin.vault.CardTranslator
import app.munin.vault.KnowledgeRepository
import app.munin.vault.RetentionEngine
import app.munin.vault.SampleReels
import app.munin.vault.TranslationResult
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.time.Instant

/**
 * The Card ViewModel loads a memory's typed Card from [KnowledgeRepository.card] into UI state, and
 * distinguishes an honest not-found (null) from a loaded Card. The `memoryId` nav arg is read from a
 * [SavedStateHandle], so tests seed it directly.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CardViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a present card is loaded into state with loading cleared`() =
        runTest {
            val card =
                Card(
                    memoryId = MemoryId("mem1"),
                    kind = CardKind.RECIPE,
                    title = "Cacio e Pepe",
                    fields = listOf(CardField("ingredient", listOf(assertedStr("pasta")))),
                )
            val vm =
                CardViewModel(FakeKnowledge(card = card), FakeRetention(), savedState("mem1"), NoTranslator, NoSamples)

            advanceUntilIdle()

            val state = vm.uiState.value
            assertThat(state.loading).isFalse()
            assertThat(state.notFound).isFalse()
            assertThat(state.card).isEqualTo(card)
            assertThat(state.translatableLanguage).isNull()
        }

    @Test
    fun `a sample reel's card is marked as a sample, and a captured one is not`() =
        runTest {
            val card = Card(MemoryId("mem1"), CardKind.RECIPE, title = "Dal tadka", fields = emptyList())
            val samples = FakeSamples(setOf(MemoryId("mem1")))
            val sample =
                CardViewModel(FakeKnowledge(card = card), FakeRetention(), savedState("mem1"), NoTranslator, samples)
            val captured =
                CardViewModel(FakeKnowledge(card = card), FakeRetention(), savedState("mem2"), NoTranslator, samples)

            advanceUntilIdle()

            assertThat(sample.uiState.value.isSample).isTrue()
            assertThat(captured.uiState.value.isSample).isFalse()
        }

    @Test
    fun `a non-English card offers Translate, and an unavailable translation says so`() =
        runTest {
            val step = CardField("step", listOf(assertedStr("x")))
            val card = Card(MemoryId("mem1"), CardKind.RECIPE, title = null, fields = listOf(step))
            val translator = HindiTranslator(TranslationResult.UNAVAILABLE)
            val vm =
                CardViewModel(FakeKnowledge(card = card), FakeRetention(), savedState("mem1"), translator, NoSamples)
            advanceUntilIdle()
            assertThat(vm.uiState.value.translatableLanguage).isEqualTo("hi")

            vm.translate()
            advanceUntilIdle()

            assertThat(translator.asked).isEqualTo(1)
            assertThat(vm.uiState.value.translating).isFalse()
            assertThat(vm.uiState.value.translationUnavailable).isTrue()
            assertThat(vm.uiState.value.translatableLanguage).isEqualTo("hi")
        }

    @Test
    fun `a missing card resolves to notFound`() =
        runTest {
            val vm =
                CardViewModel(FakeKnowledge(card = null), FakeRetention(), savedState("ghost"), NoTranslator, NoSamples)

            advanceUntilIdle()

            val state = vm.uiState.value
            assertThat(state.loading).isFalse()
            assertThat(state.notFound).isTrue()
            assertThat(state.loadFailed).isFalse()
            assertThat(state.card).isNull()
        }

    @Test
    fun `a failed card read is an error rather than an empty card`() =
        runTest {
            val knowledge =
                object : KnowledgeRepository by FakeKnowledge() {
                    override suspend fun card(memoryId: MemoryId): Card? = throw IOException("read unavailable")
                }
            val retention = FakeRetention()
            val vm = CardViewModel(knowledge, retention, savedState("mem1"), NoTranslator, NoSamples)

            advanceUntilIdle()

            val state = vm.uiState.value
            assertThat(state.loading).isFalse()
            assertThat(state.loadFailed).isTrue()
            assertThat(state.notFound).isFalse()
            assertThat(state.card).isNull()
            assertThat(state.translatableLanguage).isNull()
            assertThat(retention.deleted).isNull()
        }

    @Test
    fun `a failed redaction count does not publish a partial snapshot`() =
        runTest {
            val knowledge =
                object : KnowledgeRepository by FakeKnowledge(card = sampleCard()) {
                    override suspend fun redactedFieldCount(memoryId: MemoryId): Int =
                        throw IOException("read unavailable")
                }
            val vm = CardViewModel(knowledge, FakeRetention(), savedState("mem1"), NoTranslator, NoSamples)

            advanceUntilIdle()

            val state = vm.uiState.value
            assertThat(state.loading).isFalse()
            assertThat(state.loadFailed).isTrue()
            assertThat(state.notFound).isFalse()
            assertThat(state.card).isNull()
            assertThat(state.rejectedCount).isEqualTo(0)
        }

    @Test
    fun `retry loads the same card once and clears the failure`() =
        runTest {
            val requested = mutableListOf<MemoryId>()
            val ready = CompletableDeferred<Card?>()
            val knowledge =
                object : KnowledgeRepository by FakeKnowledge() {
                    override suspend fun card(memoryId: MemoryId): Card? {
                        requested += memoryId
                        if (requested.size == 1) throw IOException("read unavailable")
                        return ready.await()
                    }
                }
            val vm = CardViewModel(knowledge, FakeRetention(), savedState("mem1"), NoTranslator, NoSamples)
            advanceUntilIdle()
            assertThat(vm.uiState.value.loadFailed).isTrue()

            vm.retryLoad()
            vm.retryLoad()
            assertThat(vm.uiState.value.loading).isTrue()
            assertThat(vm.uiState.value.loadFailed).isFalse()
            runCurrent()
            assertThat(requested).containsExactly(MemoryId("mem1"), MemoryId("mem1")).inOrder()

            val card = sampleCard()
            ready.complete(card)
            advanceUntilIdle()

            assertThat(vm.uiState.value.loading).isFalse()
            assertThat(vm.uiState.value.loadFailed).isFalse()
            assertThat(vm.uiState.value.notFound).isFalse()
            assertThat(vm.uiState.value.card).isEqualTo(card)
            vm.retryLoad()
            advanceUntilIdle()
            assertThat(requested).hasSize(2)
        }

    @Test
    fun `clearing the view model cancels a read without reporting failure`() =
        runTest {
            var cancelled = false
            val knowledge =
                object : KnowledgeRepository by FakeKnowledge() {
                    override suspend fun card(memoryId: MemoryId): Card? =
                        try {
                            awaitCancellation()
                        } finally {
                            cancelled = true
                        }
                }
            val vm = CardViewModel(knowledge, FakeRetention(), savedState("mem1"), NoTranslator, NoSamples)
            val store = ViewModelStore().apply { put("card", vm) }
            runCurrent()

            store.clear()
            advanceUntilIdle()

            assertThat(cancelled).isTrue()
            assertThat(vm.uiState.value.loadFailed).isFalse()
            assertThat(vm.uiState.value.notFound).isFalse()
        }

    @Test
    fun `a delayed initial read cannot restore a deleted card`() =
        runTest {
            val ready = CompletableDeferred<Card?>()
            val knowledge =
                object : KnowledgeRepository by FakeKnowledge() {
                    override suspend fun card(memoryId: MemoryId): Card? = ready.await()
                }
            val vm = CardViewModel(knowledge, FakeRetention(), savedState("mem1"), NoTranslator, NoSamples)
            runCurrent()
            vm.confirmDelete()
            runCurrent()
            assertThat(vm.uiState.value.deleted).isTrue()

            ready.complete(sampleCard())
            advanceUntilIdle()
            vm.retryLoad()

            assertThat(vm.uiState.value.deleted).isTrue()
            assertThat(vm.uiState.value.card).isNull()
            assertThat(vm.uiState.value.loadFailed).isFalse()
        }

    @Test
    fun `an initial read finishes while a deletion is pending`() =
        runTest {
            val ready = CompletableDeferred<Card?>()
            val deletion = CompletableDeferred<AppResult<Unit>>()
            val knowledge =
                object : KnowledgeRepository by FakeKnowledge() {
                    override suspend fun card(memoryId: MemoryId): Card? = ready.await()
                }
            val retention =
                object : RetentionEngine by FakeRetention() {
                    override suspend fun hardDelete(id: MemoryId): AppResult<Unit> = deletion.await()
                }
            val vm = CardViewModel(knowledge, retention, savedState("mem1"), NoTranslator, NoSamples)
            runCurrent()
            vm.confirmDelete()
            runCurrent()
            assertThat(vm.uiState.value.deleting).isTrue()

            val card = sampleCard()
            ready.complete(card)
            runCurrent()
            assertThat(vm.uiState.value.loading).isFalse()
            assertThat(vm.uiState.value.deleting).isTrue()

            deletion.complete(AppResult.Failure(MuninError.Storage("delete unavailable", null)))
            advanceUntilIdle()

            assertThat(vm.uiState.value.loading).isFalse()
            assertThat(vm.uiState.value.card).isEqualTo(card)
            assertThat(vm.uiState.value.deleted).isFalse()
            assertThat(vm.uiState.value.deleteFailed).isTrue()
        }

    @Test
    fun `optional language failure still displays the card`() =
        runTest {
            val card = sampleCard()
            val translator =
                object : CardTranslator by NoTranslator {
                    override suspend fun sourceLanguage(memoryId: MemoryId): String? =
                        throw IOException("read unavailable")
                }
            val vm =
                CardViewModel(FakeKnowledge(card = card), FakeRetention(), savedState("mem1"), translator, NoSamples)

            advanceUntilIdle()

            assertThat(vm.uiState.value.loading).isFalse()
            assertThat(vm.uiState.value.loadFailed).isFalse()
            assertThat(vm.uiState.value.card).isEqualTo(card)
            assertThat(vm.uiState.value.translatableLanguage).isNull()
        }

    // --- Deletion ---

    @Test
    fun `confirming a delete targets this memory and reports success`() =
        runTest {
            val retention = FakeRetention()
            val vm = CardViewModel(FakeKnowledge(card = null), retention, savedState("mem1"), NoTranslator, NoSamples)
            advanceUntilIdle()

            vm.confirmDelete()
            advanceUntilIdle()

            assertThat(retention.deleted).isEqualTo(MemoryId("mem1"))
            assertThat(vm.uiState.value.deleted).isTrue()
            assertThat(vm.uiState.value.deleting).isFalse()
        }

    @Test
    fun `requesting a delete does not delete anything on its own`() =
        runTest {
            val retention = FakeRetention()
            val vm = CardViewModel(FakeKnowledge(card = null), retention, savedState("mem1"), NoTranslator, NoSamples)
            advanceUntilIdle()

            vm.requestDelete()
            advanceUntilIdle()

            // Irreversible, so the first tap only asks.
            assertThat(retention.deleted).isNull()
            assertThat(vm.uiState.value.confirmingDelete).isTrue()
            assertThat(vm.uiState.value.deleted).isFalse()
        }

    @Test
    fun `cancelling leaves the memory alone`() =
        runTest {
            val retention = FakeRetention()
            val vm = CardViewModel(FakeKnowledge(card = null), retention, savedState("mem1"), NoTranslator, NoSamples)
            advanceUntilIdle()

            vm.requestDelete()
            vm.cancelDelete()
            advanceUntilIdle()

            assertThat(retention.deleted).isNull()
            assertThat(vm.uiState.value.confirmingDelete).isFalse()
        }

    @Test
    fun `a failed delete is reported as failed, not as deleted`() =
        runTest {
            // The cascade is one transaction, so a failure means nothing was removed. Reporting
            // success here would tell a user their data is gone when it is still on the device.
            val vm =
                CardViewModel(
                    FakeKnowledge(card = null),
                    FakeRetention(fail = true),
                    savedState("mem1"),
                    NoTranslator,
                    NoSamples,
                )
            advanceUntilIdle()

            vm.confirmDelete()
            advanceUntilIdle()

            assertThat(vm.uiState.value.deleted).isFalse()
            assertThat(vm.uiState.value.deleteFailed).isTrue()
            assertThat(vm.uiState.value.deleting).isFalse()
        }

    @Test
    fun `a screen opened without a memory id deletes nothing`() =
        runTest {
            // The nav arg can be missing. Deleting on a blank id would be a delete with no target.
            val retention = FakeRetention()
            val vm = CardViewModel(FakeKnowledge(card = null), retention, SavedStateHandle(), NoTranslator, NoSamples)
            advanceUntilIdle()

            vm.requestDelete()
            vm.confirmDelete()
            advanceUntilIdle()

            assertThat(retention.deleted).isNull()
            assertThat(vm.uiState.value.deleted).isFalse()
        }

    private fun sampleCard() =
        Card(
            memoryId = MemoryId("mem1"),
            kind = CardKind.RECIPE,
            title = "Cacio e Pepe",
            fields = listOf(CardField("ingredient", listOf(assertedStr("pasta")))),
        )

    private fun savedState(memoryId: String) = SavedStateHandle(mapOf("memoryId" to memoryId))

    private fun assertedStr(v: String) =
        Asserted(
            value = v,
            confidence = Confidence(0.9f),
            signalState = SignalState.OK,
            provenance = testProvenance(),
        )
}

private fun testProvenance() =
    Provenance(
        modality = Modality.CAPTION,
        modelId = null,
        runnerTier = RunnerTier.ON_DEVICE_HIGH,
        evidenceSpan = null,
        extractorVersion = "tier1@1",
        capturedAt = Instant.ofEpochMilli(0),
    )

/** A [KnowledgeRepository] fake returning fixed values for the surfaces under test. */
class FakeKnowledge(
    private val card: Card? = null,
    private val creator: CreatorPage? = null,
    private val topic: TopicPage? = null,
    private val creators: List<String> = emptyList(),
    private val topics: List<String> = emptyList(),
) : KnowledgeRepository {
    override suspend fun card(memoryId: MemoryId): Card? = card

    val rejected = mutableListOf<Triple<String, String, String>>()

    override suspend fun redactField(
        memoryId: MemoryId,
        fieldKey: String,
        valueText: String,
    ) {
        rejected += Triple(memoryId.value, fieldKey, valueText)
    }

    override suspend fun restoreRedactedFields(memoryId: MemoryId) {
        rejected.removeAll { it.first == memoryId.value }
    }

    override suspend fun redactedFieldCount(memoryId: MemoryId): Int = rejected.count { it.first == memoryId.value }

    override suspend fun creatorPage(handle: String): CreatorPage =
        creator ?: CreatorPage(handle, null, 0, emptyList(), emptyList())

    override suspend fun topicPage(topic: String): TopicPage =
        this.topic ?: TopicPage(topic, 0, emptyList(), emptyList(), emptyList())

    override suspend fun observeCreators(limit: Int): List<String> = creators

    override suspend fun observeTopics(limit: Int): List<String> = topics

    override suspend fun highConfidenceFacts(limit: Int): List<app.munin.vault.QuizFact> = emptyList()

    override suspend fun recentCards(limit: Int): List<app.munin.core.model.Card> = emptyList()
}

/**
 * A [RetentionEngine] fake. Records what it was asked to delete so the ViewModel tests can assert the
 * right memory was targeted, and can be made to fail on demand.
 */
class FakeRetention(
    private val fail: Boolean = false,
) : app.munin.vault.RetentionEngine {
    var deleted: MemoryId? = null
        private set

    override suspend fun hardDelete(id: MemoryId): app.munin.core.common.AppResult<Unit> {
        if (fail) {
            return app.munin.core.common.AppResult.Failure(
                app.munin.core.common.MuninError.Storage("boom", null),
            )
        }
        deleted = id
        return app.munin.core.common.AppResult.Success(Unit)
    }

    override suspend fun deleteFrom(app: SourceApp): AppResult<Int> = AppResult.Success(0)

    override suspend fun eraseEverything(): app.munin.core.common.AppResult<Int> =
        app.munin.core.common.AppResult.Success(0)

    override suspend fun purgeCapturedBefore(cutoffEpochMillis: Long): app.munin.core.common.AppResult<Int> =
        app.munin.core.common.AppResult.Success(0)

    override suspend fun purgeTransient(olderThanEpochMillis: Long): app.munin.core.common.AppResult<Int> =
        app.munin.core.common.AppResult.Success(0)
}

/** Sample reels that are [samples] and nothing else. Loading and removing are never reached from a card. */
private class FakeSamples(
    private val samples: Set<MemoryId> = emptySet(),
) : SampleReels {
    override val count: Flow<Int> = flowOf(samples.size)

    override suspend fun isSample(memoryId: MemoryId): Boolean = memoryId in samples

    override suspend fun load(): AppResult<Int> = AppResult.Success(0)

    override suspend fun remove(): AppResult<Int> = AppResult.Success(0)
}

private val NoSamples = FakeSamples()

private object NoTranslator : CardTranslator {
    override suspend fun sourceLanguage(memoryId: MemoryId): String? = null

    override suspend fun translate(memoryId: MemoryId): TranslationResult = TranslationResult.NOTHING_TO_TRANSLATE
}

private class HindiTranslator(
    private val result: TranslationResult,
) : CardTranslator {
    var asked = 0

    override suspend fun sourceLanguage(memoryId: MemoryId): String = "hi"

    override suspend fun translate(memoryId: MemoryId): TranslationResult {
        asked++
        return result
    }
}
