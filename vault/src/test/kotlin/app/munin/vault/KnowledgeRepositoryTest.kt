package app.munin.vault

import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.database.dao.CardFieldDao
import app.munin.core.database.dao.FieldRedactionDao
import app.munin.core.database.dao.MemoryDao
import app.munin.core.database.entity.CardFieldEntity
import app.munin.core.database.entity.FieldRedactionEntity
import app.munin.core.database.entity.MemoryFtsEntity
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.TopicCountRow
import app.munin.core.model.CardKind
import app.munin.core.model.MemoryId
import app.munin.vault.internal.KnowledgeRepositoryImpl
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class KnowledgeRepositoryTest {
    private val dispatchers =
        object : DispatcherProvider {
            override val io = Dispatchers.Unconfined
            override val default = Dispatchers.Unconfined
            override val main = Dispatchers.Unconfined
        }

    private fun repo(
        cardFieldDao: CardFieldDao = FakeCardFieldDao(),
        memoryDao: MemoryDao = FakeMemoryDao(),
        redactionDao: FieldRedactionDao = FakeFieldRedactionDao(),
    ) = KnowledgeRepositoryImpl(
        memoryDao,
        cardFieldDao,
        redactionDao,
        object : MuninClock {
            override fun now(): java.time.Instant = java.time.Instant.ofEpochMilli(0)
        },
        dispatchers,
    )

    @Test
    fun `card() maps card_field rows into a Card grouped by field key`() =
        runTest {
            val memId = MemoryId.new()
            val cardFieldDao =
                FakeCardFieldDao().apply {
                    seed(
                        cardFieldRow(memId.value, "RECIPE", "ingredient", "pasta", listIndex = 0),
                        cardFieldRow(memId.value, "RECIPE", "ingredient", "pecorino", listIndex = 1),
                        cardFieldRow(memId.value, "RECIPE", "step", "mix", listIndex = 0),
                    )
                }

            val card = repo(cardFieldDao = cardFieldDao).card(memId)!!

            assertThat(card.kind).isEqualTo(CardKind.RECIPE)
            val ingredient = card.fields.single { it.key == "ingredient" }
            assertThat(ingredient.values.map { it.value }).containsExactly("pasta", "pecorino").inOrder()
        }

    @Test
    fun `card() returns null when there are no fields`() =
        runTest {
            val card = repo().card(MemoryId.new())
            assertThat(card).isNull()
        }

    @Test
    fun `creatorPage() returns the creator's memories and count`() =
        runTest {
            val memoryDao =
                FakeMemoryDao().apply {
                    seed(
                        memoryRow("m1", handle = "@chef", topic = "pasta"),
                        memoryRow("m2", handle = "@chef", topic = "bread"),
                        memoryRow("m3", handle = "@other", topic = "cars"),
                    )
                }

            val page = repo(memoryDao = memoryDao).creatorPage("@chef")

            assertThat(page.handle).isEqualTo("@chef")
            assertThat(page.memoryCount).isEqualTo(2)
            assertThat(page.memories.map { it.id.value }).containsExactly("m1", "m2")
            assertThat(page.topics).containsExactly("pasta", "bread")
        }

    @Test
    fun `card title uses a HIGH-confidence name only, never a low-confidence guess (finding B)`() =
        runTest {
            val id = MemoryId.new()
            val dao =
                FakeCardFieldDao().apply {
                    // A PRODUCT whose only name is LOW confidence (0.5) — must NOT become the plain title.
                    insertAll(
                        listOf(
                            cardFieldRow(id.value, "PRODUCT", "name", "Maybe-A-Widget", 0).copy(provConfidence = 0.5),
                        ),
                    )
                }
            val card = repo(cardFieldDao = dao).card(id)!!
            assertThat(card.title).isNull() // low-confidence name is not promoted to a fact headline

            // A HIGH-confidence name IS used as the title.
            val id2 = MemoryId.new()
            val dao2 =
                FakeCardFieldDao().apply {
                    insertAll(listOf(cardFieldRow(id2.value, "PRODUCT", "name", "Real Widget", 0))) // 0.9 default
                }
            assertThat(repo(cardFieldDao = dao2).card(id2)!!.title).isEqualTo("Real Widget")
        }

    @Test
    fun `recentCards excludes cards from SENSITIVE memories (defense-in-depth)`() =
        runTest {
            val memoryDao =
                FakeMemoryDao().apply {
                    seed(
                        memoryRow("ok", handle = "@a", topic = "cooking"),
                        memoryRow("health", handle = "@b", topic = "diet", sensitivity = "HEALTH"),
                    )
                }
            val cardDao =
                FakeCardFieldDao().apply {
                    seed(
                        cardFieldRow("ok", "RECIPE", "ingredient", "pasta", 0),
                        cardFieldRow("health", "RECIPE", "ingredient", "supplement", 0),
                    )
                }
            val cards = repo(cardFieldDao = cardDao, memoryDao = memoryDao).recentCards(10)
            assertThat(cards.map { it.memoryId.value }).containsExactly("ok")
        }

    @Test
    fun `highConfidenceFacts returns only HIGH-band facts with genuine sibling distractors`() =
        runTest {
            val dao =
                FakeCardFieldDao().apply {
                    // Two HIGH-confidence oil facts + one LOW fact — only the HIGH ones are quiz-eligible.
                    seed(
                        // 0.9 default (HIGH)
                        cardFieldRow("m1", "RECIPE", "oil", "olive", 0),
                        // HIGH
                        cardFieldRow("m2", "RECIPE", "oil", "avocado", 0),
                        // LOW
                        cardFieldRow("m3", "RECIPE", "oil", "canola", 0).copy(provConfidence = 0.5),
                    )
                }
            val facts = repo(cardFieldDao = dao).highConfidenceFacts()
            assertThat(facts.map { it.value }).containsExactly("olive", "avocado")
            // Each fact's distractors are the OTHER real values of the same key — never fabricated.
            val olive = facts.first { it.value == "olive" }
            assertThat(olive.siblingValues).contains("avocado")
            assertThat(olive.siblingValues).doesNotContain("olive")
            assertThat(olive.siblingValues).doesNotContain("canola") // the LOW value isn't in the pool
        }

    @Test
    fun `creatorPage() excludes SENSITIVE-category memories`() =
        runTest {
            val memoryDao =
                FakeMemoryDao().apply {
                    seed(
                        memoryRow("ok", handle = "@chef", topic = "pasta"),
                        memoryRow("health", handle = "@chef", topic = "diet", sensitivity = "HEALTH"),
                        memoryRow("money", handle = "@chef", topic = "stocks", sensitivity = "FINANCIAL"),
                    )
                }

            val page = repo(memoryDao = memoryDao).creatorPage("@chef")

            // Only the non-sensitive memory surfaces; the count reflects the gated total, not the raw one.
            assertThat(page.memories.map { it.id.value }).containsExactly("ok")
            assertThat(page.memoryCount).isEqualTo(1)
            assertThat(page.topics).containsExactly("pasta")
        }

    // --- User rejection of a value ---

    @Test
    fun `a rejected value stops appearing on its Card`() =
        runTest {
            val dao =
                FakeCardFieldDao().apply {
                    seed(
                        cardFieldRow("m1", "RECIPE", "ingredient", "pasta", 0),
                        cardFieldRow("m1", "RECIPE", "ingredient", "motor oil", 1),
                    )
                }
            val redactions = FakeFieldRedactionDao()
            val repo = repo(cardFieldDao = dao, redactionDao = redactions)

            repo.redactField(MemoryId("m1"), "ingredient", "motor oil")
            val card = repo.card(MemoryId("m1"))

            val values = card!!.fields.first { it.key == "ingredient" }.values.mapNotNull { it.value }
            assertThat(values).containsExactly("pasta")
        }

    @Test
    fun `the extraction itself is left intact`() =
        runTest {
            // The record of what the model actually said is the thing this whole app rests on. A
            // rejection says the user disagreed; it must not rewrite history to agree with them.
            val dao = FakeCardFieldDao().apply { seed(cardFieldRow("m1", "RECIPE", "ingredient", "motor oil", 0)) }
            val repo = repo(cardFieldDao = dao, redactionDao = FakeFieldRedactionDao())

            repo.redactField(MemoryId("m1"), "ingredient", "motor oil")

            assertThat(dao.forMemory("m1")).hasSize(1)
            assertThat(dao.forMemory("m1").first().valueText).isEqualTo("motor oil")
        }

    @Test
    fun `rejecting every value lands on not-found rather than an empty Card`() =
        runTest {
            val dao = FakeCardFieldDao().apply { seed(cardFieldRow("m1", "RECIPE", "ingredient", "pasta", 0)) }
            val repo = repo(cardFieldDao = dao, redactionDao = FakeFieldRedactionDao())

            repo.redactField(MemoryId("m1"), "ingredient", "pasta")

            assertThat(repo.card(MemoryId("m1"))).isNull()
        }

    @Test
    fun `rejecting the same value twice is idempotent`() =
        runTest {
            val repo =
                repo(
                    cardFieldDao =
                        FakeCardFieldDao().apply {
                            seed(
                                cardFieldRow("m1", "RECIPE", "ingredient", "pasta", 0),
                            )
                        },
                    redactionDao = FakeFieldRedactionDao(),
                )

            repo.redactField(MemoryId("m1"), "ingredient", "pasta")
            repo.redactField(MemoryId("m1"), "ingredient", "pasta")

            assertThat(repo.redactedFieldCount(MemoryId("m1"))).isEqualTo(1)
        }

    @Test
    fun `restoring brings the value back`() =
        runTest {
            val repo =
                repo(
                    cardFieldDao =
                        FakeCardFieldDao().apply {
                            seed(
                                cardFieldRow("m1", "RECIPE", "ingredient", "pasta", 0),
                            )
                        },
                    redactionDao = FakeFieldRedactionDao(),
                )

            repo.redactField(MemoryId("m1"), "ingredient", "pasta")
            repo.restoreRedactedFields(MemoryId("m1"))

            assertThat(repo.card(MemoryId("m1"))).isNotNull()
            assertThat(repo.redactedFieldCount(MemoryId("m1"))).isEqualTo(0)
        }

    @Test
    fun `a rejection on one memory does not hide the same value on another`() =
        runTest {
            val repo =
                repo(
                    cardFieldDao =
                        FakeCardFieldDao().apply {
                            seed(
                                cardFieldRow("m1", "RECIPE", "ingredient", "pasta", 0),
                                cardFieldRow("m2", "RECIPE", "ingredient", "pasta", 0),
                            )
                        },
                    redactionDao = FakeFieldRedactionDao(),
                )

            repo.redactField(MemoryId("m1"), "ingredient", "pasta")

            assertThat(repo.card(MemoryId("m1"))).isNull()
            assertThat(repo.card(MemoryId("m2"))).isNotNull()
        }

    @Test
    fun `a rejected value never becomes a quiz question`() =
        runTest {
            // Worse than merely showing it again: the app would be asking the user to confirm
            // something they explicitly told it was wrong.
            val dao =
                FakeCardFieldDao().apply {
                    seed(
                        cardFieldRow("m1", "RECIPE", "ingredient", "pasta", 0),
                        cardFieldRow("m1", "RECIPE", "ingredient", "motor oil", 1),
                    )
                }
            val repo = repo(cardFieldDao = dao, redactionDao = FakeFieldRedactionDao())

            repo.redactField(MemoryId("m1"), "ingredient", "motor oil")

            val facts = repo.highConfidenceFacts(10)
            assertThat(facts.map { it.value }).doesNotContain("motor oil")
            // And not as a distractor either — that puts the words back in their mouth too.
            assertThat(facts.flatMap { it.siblingValues }).doesNotContain("motor oil")
        }

    // --- fixtures ---

    private fun cardFieldRow(
        memoryObjectId: String,
        cardKind: String,
        fieldKey: String,
        value: String,
        listIndex: Int,
    ) = CardFieldEntity(
        id = "$memoryObjectId-$cardKind-$fieldKey-$listIndex",
        memoryObjectId = memoryObjectId,
        cardKind = cardKind,
        fieldKey = fieldKey,
        valueText = value,
        valueNum = null,
        listIndex = listIndex,
        provConfidence = 0.9,
        provModality = "CAPTION",
        provModelId = null,
        provExtractorVersion = "tier1@1",
        provSignalState = "OK",
        provCapturedAt = 100L,
    )

    @Test
    fun `topic tally counts stored topics on the given memories and skips gated ones`() =
        runTest {
            val dao =
                FakeMemoryDao().apply {
                    seed(
                        memoryRow("m1", "a", "cooking"),
                        memoryRow("m2", "b", "cooking"),
                        memoryRow("m3", "c", "fitness"),
                        memoryRow("m4", "d", "money", sensitivity = "FINANCIAL"),
                        memoryRow("m5", "e", "travel"),
                    )
                }
            val tally = app.munin.vault.internal.TopicTallyImpl(dao, dispatchers)

            val topics = tally.topicsOf(listOf("m1", "m2", "m3", "m4").map(::MemoryId))

            assertThat(topics).containsExactly(TopicCount("cooking", 2), TopicCount("fitness", 1)).inOrder()
            assertThat(tally.topicsOf(emptyList())).isEmpty()
        }

    private fun memoryRow(
        id: String,
        handle: String,
        topic: String,
        sensitivity: String = "NONE",
    ) = MemoryObjectEntity(
        id = id,
        contentFingerprint = null,
        watchCount = 1,
        sourceApp = "INSTAGRAM_REELS",
        capturedAt = 0L,
        observationMode = "UNKNOWN",
        sessionId = null,
        creatorId = null,
        creatorHandle = handle,
        summary = null,
        summaryProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
        transcript = null,
        transcriptProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
        onScreenText = null,
        onScreenTextProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
        topic = topic,
        topicProvenance = app.munin.core.database.entity.PersistedProvenance.ABSENT,
        extractionKind = "RECIPE",
        sensitivityCategory = sensitivity,
        mediaBlobId = null,
        mediaMime = null,
        mediaSize = null,
        mediaDurationMs = null,
        createdAt = 0L,
        updatedAt = 0L,
    )
}

/** In-memory [CardFieldDao] for repository tests. */
class FakeCardFieldDao : CardFieldDao {
    private val rows = mutableListOf<CardFieldEntity>()

    fun seed(vararg fields: CardFieldEntity) {
        rows += fields
    }

    override suspend fun insertAll(fields: List<CardFieldEntity>) {
        rows += fields
    }

    override suspend fun forMemory(memoryObjectId: String): List<CardFieldEntity> =
        rows.filter { it.memoryObjectId == memoryObjectId }
            .sortedWith(compareBy({ it.cardKind }, { it.fieldKey }, { it.listIndex }))

    override suspend fun deleteByMemory(memoryObjectId: String) {
        rows.removeAll { it.memoryObjectId == memoryObjectId }
    }

    // The real query JOINs memory_object for the sensitivity gate; the fake filters on confidence +
    // a text value only (sensitivity gating is exercised by the SQL-level query, not this fake).
    override suspend fun highConfidenceFields(
        minConfidence: Double,
        limit: Int,
    ): List<CardFieldEntity> =
        rows.filter { it.provConfidence >= minConfidence && it.valueText != null }
            .sortedByDescending { it.provConfidence }
            .take(limit)
}

/**
 * In-memory [MemoryDao] covering the reads the KnowledgeRepository exercises. Only the query paths
 * used by these tests are backed by real data; the rest satisfy the interface honestly.
 */
class FakeMemoryDao : MemoryDao {
    private val rows = LinkedHashMap<String, MemoryObjectEntity>()

    fun seed(vararg memories: MemoryObjectEntity) {
        memories.forEach { rows[it.id] = it }
    }

    // Mirror the real query: exclude SENSITIVE/EXCLUDED categories + honor the LIMIT.
    private val gated = setOf("HEALTH", "FINANCIAL", "SEXUAL", "MINOR")

    private fun visible(e: MemoryObjectEntity) = e.sensitivityCategory !in gated

    override fun observeByCreatorHandle(
        handle: String,
        limit: Int,
    ): Flow<List<MemoryObjectEntity>> =
        flowOf(
            rows.values.filter { it.creatorHandle == handle && visible(it) }
                .sortedByDescending { it.capturedAt }
                .take(limit),
        )

    override suspend fun countByCreatorHandle(handle: String): Int =
        rows.values.count { it.creatorHandle == handle && visible(it) }

    // Backup reads — real behaviour so these stay honest, matching the DAO's id-ordered paging.
    override suspend fun pageForBackup(
        limit: Int,
        offset: Int,
    ): List<MemoryObjectEntity> = rows.values.sortedBy { it.id }.drop(offset).take(limit)

    override suspend fun countAll(): Int = rows.size

    override fun observeByTopic(
        topic: String,
        limit: Int,
    ): Flow<List<MemoryObjectEntity>> =
        flowOf(
            rows.values.filter { it.topic == topic && visible(it) }
                .sortedByDescending { it.capturedAt }
                .take(limit),
        )

    override suspend fun countByTopic(topic: String): Int = rows.values.count { it.topic == topic && visible(it) }

    override suspend fun distinctCreators(limit: Int): List<String> =
        rows.values.filter { visible(it) }.mapNotNull { it.creatorHandle }.distinct().sorted().take(limit)

    override suspend fun topicCountsFor(
        ids: List<String>,
        limit: Int,
    ): List<TopicCountRow> =
        ids
            .mapNotNull { rows[it] }
            .filter { visible(it) && !it.topic.isNullOrEmpty() }
            .groupingBy { it.topic.orEmpty() }
            .eachCount()
            .map { (topic, count) -> TopicCountRow(topic, count) }
            .sortedWith(compareByDescending<TopicCountRow> { it.memories }.thenBy { it.topic })
            .take(limit)

    override suspend fun distinctTopics(limit: Int): List<String> =
        rows.values.filter { visible(it) }.mapNotNull { it.topic }.distinct().sorted().take(limit)

    override suspend fun countCapturedBetween(
        fromMs: Long,
        toMs: Long,
    ): Int = rows.values.count { it.capturedAt >= fromMs && it.capturedAt < toMs }

    override suspend fun getById(id: String): MemoryObjectEntity? = rows[id]

    // --- unused by these tests; satisfy the interface honestly ---
    override suspend fun upsert(entity: MemoryObjectEntity) {
        rows[entity.id] = entity
    }

    override suspend fun insertFts(entity: MemoryFtsEntity) = Unit

    override suspend fun linkSpanToMemory(
        spanId: String,
        memoryId: String,
    ) = Unit

    override suspend fun searchFts(
        query: String,
        limit: Int,
    ): List<String> = emptyList()

    override suspend fun findByFingerprint(fingerprint: String): MemoryObjectEntity? = null

    override suspend fun incrementWatchCount(
        id: String,
        updatedAt: Long,
    ) = Unit

    override fun observeRecent(limit: Int): Flow<List<MemoryObjectEntity>> = flowOf(rows.values.toList())

    override fun observeRecentNonSensitive(limit: Int): Flow<List<MemoryObjectEntity>> =
        flowOf(
            rows.values.filter { it.sensitivityCategory !in setOf("HEALTH", "FINANCIAL", "SEXUAL", "MINOR") }.take(
                limit,
            ),
        )

    override fun observeCount(): Flow<Int> = flowOf(rows.size)

    override suspend fun idsFromSource(sourceApp: String): List<String> =
        rows.values.filter { it.sourceApp == sourceApp }.map { it.id }

    override fun observeCountFromSource(sourceApp: String): Flow<Int> =
        flowOf(rows.values.count { it.sourceApp == sourceApp })

    override suspend fun deleteById(id: String) {
        rows.remove(id)
    }

    /**
     * Real behaviour, not a stub: the retention sweep's correctness depends on this honouring both
     * the cutoff and the LIMIT, and on returning oldest-first so repeated bounded passes make
     * progress instead of re-examining the same rows.
     */
    override suspend fun idsCapturedBefore(
        cutoffMs: Long,
        limit: Int,
    ): List<String> =
        rows.values
            .filter { it.capturedAt < cutoffMs }
            .sortedBy { it.capturedAt }
            .take(limit)
            .map { it.id }

    override suspend fun deleteWatchSpans(id: String) = Unit

    override suspend fun deleteCaptureEventsForMemorySession(id: String) = Unit

    override suspend fun deleteFts(id: String) = Unit

    override suspend fun deleteEmbedding(id: String) = Unit

    override suspend fun deleteVectorEmbeddings(id: String) = Unit

    override suspend fun deleteMediaSignals(id: String) = Unit

    override suspend fun deleteCardFields(id: String) = Unit

    override suspend fun deleteRevisitState(id: String) = Unit

    override suspend fun deleteFieldRedactions(id: String) = Unit

    override suspend fun scrubAiEvents(id: String) = Unit

    override suspend fun deleteIngestionJobs(id: String) = Unit

    override suspend fun linkIngestionJobToMemory(
        spanId: String,
        memoryId: String,
    ) = Unit

    override suspend fun deleteCaptureSessionIfEmpty(id: String) = Unit

    override suspend fun deleteGraphEdgesForNode(nodeId: String) = Unit

    override suspend fun deleteGraphNode(nodeId: String) = Unit

    override suspend fun deleteOrphanGraphNodes() = Unit

    // --- Erase everything ---
    // `deleteAllMemories` clears the backing store so eraseEverything count-then-clear order is
    // actually exercised; the rest are no-ops for the same reason the per-id versions above are.

    override suspend fun deleteAllWatchSpans() = Unit

    override suspend fun deleteAllCaptureEvents() = Unit

    override suspend fun deleteAllFts() = Unit

    override suspend fun deleteAllEmbeddings() = Unit

    override suspend fun deleteAllVectorEmbeddings() = Unit

    override suspend fun deleteAllMediaSignals() = Unit

    override suspend fun deleteAllCardFields() = Unit

    override suspend fun deleteAllRevisitState() = Unit

    override suspend fun deleteAllFieldRedactions() = Unit

    override suspend fun deleteAllAiEvents() = Unit

    override suspend fun deleteAllIngestionJobs() = Unit

    override suspend fun deleteAllCaptureSessions() = Unit

    override suspend fun deleteAllGraphEdges() = Unit

    override suspend fun deleteAllGraphNodes() = Unit

    override suspend fun deleteAllMemories() {
        rows.clear()
    }
}

/** In-memory [FieldRedactionDao]. Real behaviour, so the read-path filter is genuinely exercised. */
class FakeFieldRedactionDao : FieldRedactionDao {
    private val rows = mutableListOf<FieldRedactionEntity>()

    override suspend fun redact(entity: FieldRedactionEntity) {
        // REPLACE semantics: same (memory, field, value) twice is one row, as the composite PK gives.
        rows.removeAll {
            it.memoryObjectId == entity.memoryObjectId &&
                it.fieldKey == entity.fieldKey &&
                it.valueText == entity.valueText
        }
        rows += entity
    }

    override suspend fun restore(
        memoryId: String,
        fieldKey: String,
        valueText: String,
    ) {
        rows.removeAll { it.memoryObjectId == memoryId && it.fieldKey == fieldKey && it.valueText == valueText }
    }

    override suspend fun forMemory(memoryId: String): List<FieldRedactionEntity> =
        rows.filter { it.memoryObjectId == memoryId }

    override suspend fun all(): List<FieldRedactionEntity> = rows.toList()

    override suspend fun countForMemory(memoryId: String): Int = rows.count { it.memoryObjectId == memoryId }

    override suspend fun restoreAll(memoryId: String) {
        rows.removeAll { it.memoryObjectId == memoryId }
    }
}
