package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import app.munin.core.database.entity.CardFieldEntity

/**
 * Durable store for the flattened typed-Card fields (one row per asserted field). Written post-commit
 * by the extractor's realtime sink; read by the Knowledge surfaces to assemble Cards.
 */
@Dao
interface CardFieldDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(fields: List<CardFieldEntity>)

    @Query(
        "SELECT * FROM card_field WHERE memory_object_id = :memoryObjectId " +
            "ORDER BY card_kind, field_key, list_index",
    )
    suspend fun forMemory(memoryObjectId: String): List<CardFieldEntity>

    /**
     * High-confidence card fields across ALL memories — the eligible pool for the Recall Challenge
     * quiz. Uses the `prov_confidence` index. Joins `memory_object` to exclude sensitive-category
     * memories (HEALTH/FINANCIAL/SEXUAL/MINOR) so a quiz never surfaces a sensitive fact — the same
     * gate the aggregation pages use. Only text-valued fields are eligible (a quiz answer is text).
     */
    @Query(
        "SELECT cf.* FROM card_field cf " +
            "JOIN memory_object mo ON mo.id = cf.memory_object_id " +
            "WHERE cf.prov_confidence >= :minConfidence AND cf.value_text IS NOT NULL " +
            "AND mo.sensitivity_category NOT IN ('HEALTH','FINANCIAL','SEXUAL','MINOR') " +
            // A translation is a whole caption in English, never a fact to quiz on.
            "AND cf.card_kind != '" + CardFieldEntity.TRANSLATION_KIND + "' " +
            "ORDER BY cf.prov_confidence DESC LIMIT :limit",
    )
    suspend fun highConfidenceFields(
        minConfidence: Double,
        limit: Int,
    ): List<CardFieldEntity>

    @Query("DELETE FROM card_field WHERE memory_object_id = :memoryObjectId")
    suspend fun deleteByMemory(memoryObjectId: String)

    /**
     * Writes a fresh extraction of a memory's card in one transaction, merged with what is already
     * stored by [CardFieldMerge], so a reader never sees the card half rewritten.
     */
    @Transaction
    suspend fun mergeForMemory(
        memoryObjectId: String,
        incoming: List<CardFieldEntity>,
    ) {
        val merged = CardFieldMerge.merge(forMemory(memoryObjectId), incoming)
        deleteByMemory(memoryObjectId)
        if (merged.isNotEmpty()) insertAll(merged)
    }

    /** Replaces a memory's translation rows in one transaction and leaves its card fields alone. */
    @Transaction
    suspend fun replaceTranslation(
        memoryObjectId: String,
        rows: List<CardFieldEntity>,
    ) {
        val kept = forMemory(memoryObjectId).filter { it.cardKind != CardFieldEntity.TRANSLATION_KIND }
        deleteByMemory(memoryObjectId)
        val all = kept + rows
        if (all.isNotEmpty()) insertAll(all)
    }
}

/** How a fresh extraction of a card combines with the rows already stored for it. */
internal object CardFieldMerge {
    private const val RULES_TIER = "ON_DEVICE_LOW"

    /**
     * - The rules never overwrite a model's rows: a re-run of the deterministic extractor keeps the AI card.
     * - A model's rows replace the same keys and keep the rules' other values of the same kind, such as a
     *   link only the rules found.
     * - Otherwise the new rows replace the old.
     * - Translation rows are not part of an extraction and always stay.
     */
    fun merge(
        existing: List<CardFieldEntity>,
        incoming: List<CardFieldEntity>,
    ): List<CardFieldEntity> {
        val (translation, typed) = existing.partition { it.cardKind == CardFieldEntity.TRANSLATION_KIND }
        val incomingByModel = incoming.any { it.isModelRow() }
        return when {
            !incomingByModel && typed.any { it.isModelRow() } -> existing
            incomingByModel -> {
                val kind = incoming.first().cardKind
                val keys = incoming.mapTo(HashSet()) { it.fieldKey }
                incoming + translation + typed.filter { it.cardKind == kind && it.fieldKey !in keys }
            }
            else -> incoming + translation
        }
    }

    /** Only output the privacy router routed carries reason codes; the rules' own rows don't. */
    private fun CardFieldEntity.isModelRow(): Boolean =
        !provReasonCodes.isNullOrEmpty() && provRunnerTier != null && provRunnerTier != RULES_TIER
}
