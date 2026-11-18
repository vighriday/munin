package app.munin.vault

import app.munin.core.model.Card
import app.munin.core.model.CreatorPage
import app.munin.core.model.MemoryId
import app.munin.core.model.TopicPage

/**
 * The Vault's public read surface for the knowledge surfaces — Cards (per-reel structured
 * knowledge) and the Creator / Topic aggregation pages. The implementation is `internal`; only this
 * interface crosses the module boundary, and it composes the persisted `card_field` rows +
 * query-by-creator/topic DAO paths into honest domain read-models.
 *
 * Card depth is only as rich as extraction: the generative rung is device-proof-pending, so on-device
 * Cards are as deep as the deterministic extractor made them — never fabricated to look richer.
 */
interface KnowledgeRepository {
    /** The typed Card assembled from a memory's persisted `card_field` rows, or null when it has none. */
    suspend fun card(memoryId: MemoryId): Card?

    /**
     * Hide one extracted field the user says is wrong (the rule: "rejected insights
     * suppress the pattern"). The extraction and its provenance are left exactly as recorded — this
     * records only that the user disagreed, so the audit trail never quietly disagrees with itself.
     */
    suspend fun redactField(
        memoryId: MemoryId,
        fieldKey: String,
        valueText: String,
    )

    /**
     * Undo every rejection on a memory. Deliberately all-or-nothing per memory: restoring a single
     * field would mean listing the hidden ones back on screen to pick from, which is the opposite of
     * what the user asked for. This is the route back from a mistaken tap without re-displaying
     * anything until they choose it.
     */
    suspend fun restoreRedactedFields(memoryId: MemoryId)

    /** How many fields the user has hidden on this memory. */
    suspend fun redactedFieldCount(memoryId: MemoryId): Int

    /** Everything one creator put in front of the user, aggregated from `creator_handle`. */
    suspend fun creatorPage(handle: String): CreatorPage

    /** A subject clustered across every reel whose `topic` matches. */
    suspend fun topicPage(topic: String): TopicPage

    /** The distinct creator handles, for the index tab. */
    suspend fun observeCreators(limit: Int = DEFAULT_INDEX_LIMIT): List<String>

    /** The distinct topics, for the index tab. */
    suspend fun observeTopics(limit: Int = DEFAULT_INDEX_LIMIT): List<String>

    /** The high-confidence, sensitivity-gated fact pool for the Recall Challenge quiz. */
    suspend fun highConfidenceFacts(limit: Int = DEFAULT_QUIZ_POOL): List<QuizFact>

    /** The newest Cards (fresh-Cards briefing on Home). */
    suspend fun recentCards(limit: Int = DEFAULT_RECENT_CARDS): List<Card>

    companion object {
        const val DEFAULT_INDEX_LIMIT = 100

        /** Cap on the memories materialized into a page — the true count is carried separately. */
        const val DEFAULT_PAGE_LIMIT = 200

        /** Quiz-eligible high-confidence field pool size. */
        const val DEFAULT_QUIZ_POOL = 200

        /** Fresh-Cards briefing size. */
        const val DEFAULT_RECENT_CARDS = 5

        /** Only HIGH-band (>= 0.85) facts are quiz-eligible — never test a non-confirmed claim. */
        const val QUIZ_MIN_CONFIDENCE = 0.85
    }
}
