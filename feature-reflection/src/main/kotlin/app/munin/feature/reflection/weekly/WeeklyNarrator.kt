package app.munin.feature.reflection.weekly

import android.content.Context
import app.munin.core.ai.inference.AiTasks
import app.munin.core.ai.inference.InferenceOutcome
import app.munin.core.ai.inference.InferenceRequest
import app.munin.core.ai.inference.InferenceRunner
import app.munin.core.ai.inference.MinimizedText
import app.munin.core.ai.inference.PrivateText
import app.munin.core.model.WatchSpan
import app.munin.core.routing.AiEngine
import app.munin.core.ui.component.AiOutputSource
import app.munin.feature.reflection.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.math.abs

/** What changed between the two weeks, in words, and what wrote them. */
data class WeeklyStory(
    val text: String,
    val source: AiOutputSource,
)

/** One week's totals under the labels the model reads: Munin's own labels and numbers only. */
internal data class WeekCounts(
    val reels: Int,
    val minutes: Long,
    val creators: Int,
) {
    fun asMap(extra: Map<String, Number> = emptyMap()): Map<String, Number> =
        linkedMapOf<String, Number>(
            "reels watched" to reels,
            "minutes watched" to minutes,
            "creators" to creators,
        ) + extra

    companion object {
        private const val MS_PER_MINUTE = 60_000L

        fun of(spans: List<WatchSpan>) =
            WeekCounts(
                reels = spans.size,
                minutes = Math.round(spans.sumOf { it.dwellMs }.toDouble() / MS_PER_MINUTE),
                creators = spans.mapNotNull { it.creatorHandle?.takeIf(String::isNotBlank) }.toSet().size,
            )
    }
}

/**
 * Writes What Changed in words through the hybrid inference layer (`WEEKLY_NARRATIVE`). The inputs are
 * the user's own totals, so the router keeps them on the phone, except that Boost may send the minimized
 * totals alone. The deterministic sentence from the same totals is the fallback, and a model's text is
 * used only when every number in it is one of the totals or a difference between them.
 */
class WeeklyNarrator
    @Inject
    constructor(
        private val inference: InferenceRunner,
        @ApplicationContext private val context: Context,
    ) {
        suspend fun narrate(
            thisWeek: List<WatchSpan>,
            lastWeek: List<WatchSpan>,
            newCreators: Int,
        ): WeeklyStory {
            val now = WeekCounts.of(thisWeek)
            val before = WeekCounts.of(lastWeek)
            val nowTotals = now.asMap(mapOf("new creators" to newCreators))
            val beforeTotals = before.asMap()
            val rules =
                context.getString(
                    R.string.weekly_story_rules,
                    now.reels,
                    now.minutes,
                    now.creators,
                    newCreators,
                    before.reels,
                    before.minutes,
                    before.creators,
                )
            val outcome =
                inference.run(
                    InferenceRequest(
                        definition = AiTasks.weeklyNarrative,
                        vars =
                            mapOf(
                                "thisWeek" to PrivateText.aggregate(lines(nowTotals)),
                                "lastWeek" to PrivateText.aggregate(lines(beforeTotals)),
                            ),
                        minimized =
                            mapOf(
                                "thisWeek" to MinimizedText.totals(nowTotals),
                                "lastWeek" to MinimizedText.totals(beforeTotals),
                            ),
                        fallback = { rules },
                    ),
                )
            val model = outcome as? InferenceOutcome.Model
            if (model == null || !usesOnlyNumbers(model.value, allowedNumbers(nowTotals, beforeTotals))) {
                return WeeklyStory(rules, AiOutputSource(AiEngine.RULES))
            }
            val receipt = model.receipt
            val engine = receipt.engine ?: AiEngine.GEMMA
            return WeeklyStory(
                text = model.value.trim(),
                source =
                    AiOutputSource(
                        engine = engine,
                        modelId = receipt.modelId.takeIf { receipt.engine != null },
                        sentOrigin = receipt.origin.takeIf { engine == AiEngine.CLOUD },
                        reasons = receipt.reasons,
                    ),
            )
        }

        private fun lines(totals: Map<String, Number>): String =
            totals.entries.joinToString("\n") { (label, value) -> "$label: $value" }

        /** The totals themselves, and the difference between each pair the two weeks share. */
        private fun allowedNumbers(
            now: Map<String, Number>,
            before: Map<String, Number>,
        ): Set<Long> {
            val values = (now.values + before.values).map { it.toLong() }
            val differences =
                now.mapNotNull { (label, value) -> before[label]?.let { abs(value.toLong() - it.toLong()) } }
            return (values + differences).toSet()
        }
    }

private val NUMBER = Regex("\\d+")

/** True when every number written in [text] is one of [allowed]. */
internal fun usesOnlyNumbers(
    text: String,
    allowed: Set<Long>,
): Boolean = NUMBER.findAll(text).all { match -> match.value.toLongOrNull()?.let { it in allowed } == true }
