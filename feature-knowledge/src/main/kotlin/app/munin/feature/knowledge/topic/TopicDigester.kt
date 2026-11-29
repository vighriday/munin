package app.munin.feature.knowledge.topic

import app.munin.core.ai.inference.AiTasks
import app.munin.core.ai.inference.InferenceOutcome
import app.munin.core.ai.inference.InferenceRequest
import app.munin.core.ai.inference.InferenceRunner
import app.munin.core.ai.inference.PrivateText
import app.munin.core.ai.inference.TopicDigest
import app.munin.core.ai.inference.TopicPoint
import app.munin.core.model.MemoryObject
import app.munin.core.routing.AiEngine
import app.munin.core.ui.component.AiOutputSource
import javax.inject.Inject

/** One thing learned about a topic, and the memories that say so. */
data class LearnedPoint(
    val text: String,
    val sourceIds: List<String>,
)

/** "What you've learned" about a topic, and what wrote it. */
data class TopicLearned(
    val points: List<LearnedPoint>,
    val source: AiOutputSource,
)

/**
 * Builds a topic's "What you've learned" through the hybrid inference layer (`TOPIC_DIGEST`). The input is
 * the user's own history, so the router keeps it on the phone. The deterministic fallback lists each
 * reel's own stored takeaway, cited to that reel. A model's points are kept only when every one cites
 * memories that were actually given to it; a point citing anything else is dropped, and if none survive
 * the fallback stands, so no point is ever shown without a real source.
 */
class TopicDigester
    @Inject
    constructor(
        private val inference: InferenceRunner,
    ) {
        /** The digest of [memories] under [topic], or null when none of them has a takeaway to learn from. */
        suspend fun learned(
            topic: String,
            memories: List<MemoryObject>,
        ): TopicLearned? {
            val sources =
                memories
                    .mapNotNull { memory -> memory.takeaway()?.let { memory.id.value to it } }
                    .distinctBy { it.first }
                    .take(MAX_MEMORIES)
            if (sources.isEmpty()) return null
            val given = sources.map { it.first }.toSet()
            val rules = TopicDigest(sources.take(MAX_POINTS).map { (id, text) -> TopicPoint(text, listOf(id)) })
            val outcome =
                inference.run(
                    InferenceRequest(
                        definition = AiTasks.topicDigest,
                        vars =
                            mapOf(
                                "topic" to PrivateText.of(topic),
                                "memories" to
                                    PrivateText.of(sources.joinToString("\n") { (id, text) -> "$id: $text" }),
                            ),
                        fallback = { rules },
                    ),
                )
            val model = outcome as? InferenceOutcome.Model
            val supported = model?.value?.let { supportedPoints(it, given) }.orEmpty()
            if (model == null || supported.isEmpty()) {
                val points = rules.points.map { LearnedPoint(it.text, it.sourceIds) }
                return TopicLearned(points, AiOutputSource(AiEngine.RULES))
            }
            val receipt = model.receipt
            return TopicLearned(
                points = supported,
                source =
                    AiOutputSource(
                        engine = receipt.engine ?: AiEngine.GEMMA,
                        modelId = receipt.modelId.takeIf { receipt.engine != null },
                        reasons = receipt.reasons,
                    ),
            )
        }

        /** The model's points whose every citation is one of the [given] memories, with at least one. */
        private fun supportedPoints(
            digest: TopicDigest,
            given: Set<String>,
        ): List<LearnedPoint> =
            digest.points
                .map { point -> LearnedPoint(point.text.trim(), point.sourceIds.map(String::trim).distinct()) }
                .filter { it.text.isNotEmpty() && it.sourceIds.isNotEmpty() && it.sourceIds.all { id -> id in given } }
                .take(MAX_POINTS)

        /** What a memory says, in its own stored words: the summary, else the transcript. */
        private fun MemoryObject.takeaway(): String? =
            (summary?.value ?: transcript?.value)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.take(MAX_TAKEAWAY_CHARS)

        private companion object {
            const val MAX_MEMORIES = 12
            const val MAX_POINTS = 5
            const val MAX_TAKEAWAY_CHARS = 280
        }
    }
