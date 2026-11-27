package app.munin.vault.internal

import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.database.dao.CardFieldDao
import app.munin.core.database.dao.FieldRedactionDao
import app.munin.core.database.dao.MemoryDao
import app.munin.core.database.entity.FieldRedactionEntity
import app.munin.core.model.Card
import app.munin.core.model.CreatorPage
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.SessionId
import app.munin.core.model.TopicPage
import app.munin.vault.KnowledgeRepository
import app.munin.vault.KnowledgeRepository.Companion.DEFAULT_PAGE_LIMIT
import app.munin.vault.QuizFact
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Room-backed [KnowledgeRepository]. Kept `internal` — bound to the interface via Hilt. Reads compose
 * the persisted `card_field` rows (Cards) and the query-by-creator/topic paths (pages) into honest
 * domain read-models, reusing the vault's [MemoryObjectEntity.toDomain] mapper so a page's memories
 * carry their real per-field provenance. All DB work runs on the IO dispatcher.
 */
internal class KnowledgeRepositoryImpl
    @Inject
    constructor(
        private val memoryDao: MemoryDao,
        private val cardFieldDao: CardFieldDao,
        private val redactionDao: FieldRedactionDao,
        private val clock: MuninClock,
        private val dispatchers: DispatcherProvider,
    ) : KnowledgeRepository {
        override suspend fun card(memoryId: MemoryId): Card? =
            withContext(dispatchers.io) {
                val rejected =
                    redactionDao.forMemory(memoryId.value)
                        .mapTo(mutableSetOf()) { it.memoryObjectId to (it.fieldKey to it.valueText) }
                cardOf(memoryId, rejected)?.let { card ->
                    // The session it was watched in, so the card's source link can replay that feed.
                    card.copy(sessionId = memoryDao.getById(memoryId.value)?.sessionId?.let(::SessionId))
                }
            }

        /**
         * Build a memory's Card with the user's rejections applied.
         *
         * Every path that turns `card_field` rows into something a user sees goes through here. That
         * is not tidiness: a rejected value reaching Home's fresh-Cards strip, or becoming a Recall
         * Challenge question, would be the app repeating back something the user explicitly said was
         * wrong — and quizzing them on it is worse than merely showing it.
         *
         * `toCard` returns null when nothing survives, so rejecting every value on a memory lands on
         * the honest not-found state rather than an empty Card.
         */
        private suspend fun cardOf(
            memoryId: MemoryId,
            rejected: Set<Pair<String, Pair<String, String>>>,
        ): Card? =
            cardFieldDao.forMemory(memoryId.value)
                .filterNot { (it.memoryObjectId to (it.fieldKey to it.valueText)) in rejected }
                .toCard(memoryId)

        /** Every rejection, keyed the way the read paths compare. */
        private suspend fun allRejected(): Set<Pair<String, Pair<String, String>>> =
            redactionDao.all().mapTo(mutableSetOf()) { it.memoryObjectId to (it.fieldKey to it.valueText) }

        override suspend fun redactField(
            memoryId: MemoryId,
            fieldKey: String,
            valueText: String,
        ) = withContext(dispatchers.io) {
            redactionDao.redact(
                FieldRedactionEntity(
                    memoryObjectId = memoryId.value,
                    fieldKey = fieldKey,
                    valueText = valueText,
                    redactedAt = clock.now().toEpochMilli(),
                ),
            )
        }

        override suspend fun restoreRedactedFields(memoryId: MemoryId) =
            withContext(dispatchers.io) { redactionDao.restoreAll(memoryId.value) }

        override suspend fun redactedFieldCount(memoryId: MemoryId): Int =
            withContext(dispatchers.io) { redactionDao.countForMemory(memoryId.value) }

        override suspend fun creatorPage(handle: String): CreatorPage =
            withContext(dispatchers.io) {
                // LIMIT-bounded + sensitivity-gated at the query; the true (gated) total comes from a
                // separate COUNT so we never materialize an unbounded set to size it.
                val memories =
                    memoryDao.observeByCreatorHandle(
                        handle,
                        DEFAULT_PAGE_LIMIT,
                    ).first().map { it.toDomain() }
                CreatorPage(
                    handle = handle,
                    displayName = memories.firstNotNullOfOrNull { it.creator?.displayName },
                    memoryCount = memoryDao.countByCreatorHandle(handle),
                    memories = memories,
                    topics = memories.mapNotNull { it.topic?.value }.distinct(),
                )
            }

        override suspend fun topicPage(topic: String): TopicPage =
            withContext(dispatchers.io) {
                val memories = memoryDao.observeByTopic(topic, DEFAULT_PAGE_LIMIT).first().map { it.toDomain() }
                TopicPage(
                    topic = topic,
                    memoryCount = memoryDao.countByTopic(topic),
                    memories = memories,
                    creators = memories.creatorHandles(),
                )
            }

        override suspend fun observeCreators(limit: Int): List<String> =
            withContext(dispatchers.io) { memoryDao.distinctCreators(limit) }

        override suspend fun observeTopics(limit: Int): List<String> =
            withContext(dispatchers.io) { memoryDao.distinctTopics(limit) }

        override suspend fun highConfidenceFacts(limit: Int): List<QuizFact> =
            withContext(dispatchers.io) {
                val rejected = allRejected()
                val rows =
                    cardFieldDao.highConfidenceFields(KnowledgeRepository.QUIZ_MIN_CONFIDENCE, limit)
                        // A value the user rejected must never become a quiz question, and must not
                        // become a distractor either — both would put words back in their mouth.
                        .filterNot { (it.memoryObjectId to (it.fieldKey to it.valueText)) in rejected }
                // Sibling values = other real values of the same fieldKey across the pool → genuine
                // (never fabricated) distractors. Exclude the fact's own value.
                val byKey = rows.groupBy { it.fieldKey }
                rows.mapNotNull { row ->
                    val value = row.valueText ?: return@mapNotNull null
                    val siblings =
                        byKey[row.fieldKey]
                            .orEmpty()
                            .mapNotNull { it.valueText }
                            .filter { it != value }
                            .distinct()
                    QuizFact(
                        sourceMemoryId = MemoryId(row.memoryObjectId),
                        cardKind = row.cardKind,
                        fieldKey = row.fieldKey,
                        value = value,
                        siblingValues = siblings,
                    )
                }
            }

        override suspend fun recentCards(limit: Int): List<Card> =
            withContext(dispatchers.io) {
                // Newest memories that actually have persisted card_field rows → their Cards. Scan a
                // bounded multiple of `limit` recent memories (most have no Card yet) and stop at `limit`.
                // observeRecent is NOT sensitivity-gated (it's the general stream), so exclude
                // SENSITIVE/EXCLUDED categories here — a fresh Card on Home must never surface a
                // sensitive reel (defense-in-depth; same gate as the creator/topic pages).
                val rejected = allRejected()
                val out = mutableListOf<Card>()
                for (entity in memoryDao.observeRecent(limit * RECENT_SCAN_FACTOR).first()) {
                    if (entity.sensitivityCategory in SENSITIVE_CATEGORIES) continue
                    cardOf(MemoryId(entity.id), rejected)?.let { out += it }
                    if (out.size >= limit) break
                }
                out
            }

        private fun List<MemoryObject>.creatorHandles(): List<String> = mapNotNull { it.creator?.handle }.distinct()

        private companion object {
            /** Scan this multiple of the requested card count in recent memories (most have no Card). */
            const val RECENT_SCAN_FACTOR = 8

            /** Categories that map to SensitivityLevel SENSITIVE/EXCLUDED — never surfaced in aggregates. */
            val SENSITIVE_CATEGORIES = setOf("HEALTH", "FINANCIAL", "SEXUAL", "MINOR")
        }
    }
