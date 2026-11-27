package app.munin.feature.recall

import app.munin.core.common.AppResult
import app.munin.core.common.MuninLogger
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.vault.GraphRepository
import app.munin.vault.MemoryRepository
import app.munin.vault.VectorIndex
import app.munin.vault.WatchSpanRepository
import javax.inject.Inject

/**
 * Recall's hybrid retrieval engine — a pure, Android-free use case. Runs four
 * independent legs and fuses them with Reciprocal Rank Fusion:
 *
 *  1. **Semantic** — vector kNN over embeddings (live; ranks by lexical overlap until EmbeddingGemma
 *     is provisioned on-device, then by meaning — same code).
 *  2. **Lexical** — FTS4 MATCH over the indexed text (live).
 *  3. **Behavioral** — attention-ranked boosts for memories already matched by the query.
 *  4. **Graph** — memories one hop from the top text hits in the Memory Graph. The graph has no edges
 *     until the graph builder runs, so this leg contributes NOTHING today — honestly empty,
 *     not stubbed — and lights up automatically once edges exist.
 *
 * RRF needs no cross-leg score calibration and an item found by multiple legs outranks a single-leg
 * hit. `why` reports which legs matched, seeding the match explanation.
 */
class RecallSearch
    @Inject
    constructor(
        private val vectorIndex: VectorIndex,
        private val memories: MemoryRepository,
        private val watchSpans: WatchSpanRepository,
        private val graph: GraphRepository,
        private val logger: MuninLogger,
    ) {
        suspend fun search(
            query: String,
            k: Int = DEFAULT_K,
        ): List<RankedMemory> {
            val trimmed = query.trim()
            if (trimmed.isBlank()) return emptyList()

            val semantic = semanticLeg(trimmed, k)
            val lexical = lexicalLeg(trimmed, k)
            val queryMatches = (semantic + lexical).toSet()
            // Attention can boost a match, but cannot make an unrelated memory match an unknown query.
            val behavioral = behavioralLeg(k).filter { it in queryMatches }
            val graphLeg = graphLeg(semantic + lexical, k)

            val fused =
                RankFusion.rrf(
                    legs =
                        listOf(
                            RankedLeg(LEG_SEMANTIC, semantic),
                            RankedLeg(LEG_LEXICAL, lexical),
                            RankedLeg(LEG_BEHAVIORAL, behavioral),
                            RankedLeg(LEG_GRAPH, graphLeg),
                        ),
                    limit = k,
                )

            val results =
                fused.mapNotNull { hit ->
                    val memory = memories.getById(hit.id) ?: return@mapNotNull null
                    RankedMemory(
                        memory = memory,
                        score = hit.score.toFloat(),
                        why = whyMatched(memory, hit),
                    )
                }
            // Diagnostic (no captured content, just counts): which leg produced what, and how many
            // fused hits survived hydration. Lets us see WHY recall is empty without logging any text.
            logger.i(
                TAG,
                "recall legs sem=${semantic.size} lex=${lexical.size} beh=${behavioral.size} " +
                    "graph=${graphLeg.size} → fused=${fused.size} hydrated=${results.size}",
            )
            return results
        }

        private suspend fun semanticLeg(
            query: String,
            k: Int,
        ): List<MemoryId> =
            when (val r = vectorIndex.query(query, k)) {
                is AppResult.Success ->
                    r.data.filter { it.similarity.isFinite() && it.similarity > 0f }.map { it.id }
                is AppResult.Failure -> emptyList()
            }

        private suspend fun lexicalLeg(
            query: String,
            k: Int,
        ): List<MemoryId> = memories.searchLexical(toFtsMatch(query), k)

        private suspend fun behavioralLeg(k: Int): List<MemoryId> = watchSpans.topByAttention(k).map(::MemoryId)

        /** Expand the graph one hop from the strongest text hits (the query seeds, then we walk). */
        private suspend fun graphLeg(
            seeds: List<MemoryId>,
            k: Int,
        ): List<MemoryId> =
            seeds.distinct().take(GRAPH_SEEDS).flatMap { graph.relatedMemories(it, k) }.distinct().take(k)

        /**
         * Turn a free-text query into a safe FTS4 MATCH expression: split into tokens, drop anything
         * with FTS operator chars, OR the terms so any one matching contributes. Empty ⇒ no lexical hits.
         */
        private fun toFtsMatch(query: String): String =
            query
                .split(Regex("\\s+"))
                .map { it.filter(Char::isLetterOrDigit) }
                .filter { it.isNotBlank() }
                .joinToString(" OR ")

        private fun whyMatched(
            memory: MemoryObject,
            hit: FusedHit,
        ): List<String> =
            buildList {
                add("matched: ${hit.legs.distinct().joinToString(" + ")}")
                memory.creator?.handle?.let { add("by $it") }
                memory.topic?.value?.let { add("topic: $it") }
            }

        private companion object {
            const val TAG = "RecallSearch"
            const val DEFAULT_K = 20
            const val GRAPH_SEEDS = 5
            const val LEG_SEMANTIC = "semantic"
            const val LEG_LEXICAL = "lexical"
            const val LEG_BEHAVIORAL = "behavioral"
            const val LEG_GRAPH = "graph"
        }
    }
