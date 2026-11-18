package app.munin.feature.recall

import app.munin.core.model.MemoryId

/** A named ranked list of candidate ids from one retrieval leg (semantic/lexical/behavioral/graph). */
data class RankedLeg(
    val name: String,
    val ids: List<MemoryId>,
)

/** A fused result: the memory id, its combined RRF score, and which legs contributed. */
data class FusedHit(
    val id: MemoryId,
    val score: Double,
    val legs: List<String>,
)

/**
 * Reciprocal Rank Fusion (Cormack et al.) — the query-agnostic combiner for Recall's hybrid engine
 * Each leg contributes `1 / (K + rank)` for every id it ranks; scores sum across
 * legs, so an item found by MULTIPLE legs outranks one found by a single strong leg. Rank-based, so it
 * needs no score calibration between legs (cosine vs FTS vs attention are not comparable raw).
 *
 * Pure and Android-free → unit-testable. Empty legs contribute nothing (the graph/behavioral legs are
 * simply absent from the sum until their data exists), so the fusion degrades gracefully.
 */
object RankFusion {
    private const val K = 60.0

    fun rrf(
        legs: List<RankedLeg>,
        limit: Int,
    ): List<FusedHit> {
        val scores = mutableMapOf<MemoryId, Double>()
        val contributors = mutableMapOf<MemoryId, MutableList<String>>()

        legs.forEach { leg ->
            leg.ids.forEachIndexed { rank, id ->
                scores[id] = (scores[id] ?: 0.0) + 1.0 / (K + rank + 1)
                contributors.getOrPut(id) { mutableListOf() }.add(leg.name)
            }
        }

        return scores.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { (id, score) -> FusedHit(id, score, contributors[id].orEmpty()) }
    }
}
