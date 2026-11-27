package app.munin.feature.mirror

import android.content.Context
import app.munin.core.ai.inference.AiTasks
import app.munin.core.ai.inference.InferenceOutcome
import app.munin.core.ai.inference.InferenceRequest
import app.munin.core.ai.inference.InferenceRunner
import app.munin.core.ai.inference.MinimizedText
import app.munin.core.ai.inference.PrivateText
import app.munin.core.common.MuninClock
import app.munin.core.model.WatchSpan
import app.munin.core.routing.AiEngine
import app.munin.core.ui.component.AiOutputSource
import app.munin.vault.WatchSpanRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.ZoneId
import javax.inject.Inject

/** "This week" in a few sentences, and what wrote them. */
data class WeekStory(
    val text: String,
    val source: AiOutputSource,
)

/**
 * The totals of one week of watching, under the labels the model reads. Only Munin's own labels and
 * numbers, so the minimized form Boost may send carries no item text at all.
 */
internal data class WeekTotals(
    val reels: Int,
    val minutes: Long,
    val creators: Int,
    val rewatched: Int,
    val lateNight: Int,
    val memories: Int,
) {
    fun asMap(): Map<String, Number> =
        linkedMapOf(
            "reels watched" to reels,
            "minutes watched" to minutes,
            "creators" to creators,
            "rewatched reels" to rewatched,
            "reels after midnight" to lateNight,
            "reels kept as memories" to memories,
        )

    fun lines(): String = asMap().entries.joinToString("\n") { (label, value) -> "$label: $value" }

    /** Every number the model may repeat. */
    fun numbers(): Set<Long> = asMap().values.map { it.toLong() }.toSet()

    companion object {
        private const val MS_PER_MINUTE = 60_000L
        private const val LATE_NIGHT_END_HOUR = 5

        fun of(
            spans: List<WatchSpan>,
            zone: ZoneId = ZoneId.systemDefault(),
        ) = WeekTotals(
            reels = spans.size,
            minutes = Math.round(spans.sumOf { it.dwellMs }.toDouble() / MS_PER_MINUTE),
            creators = spans.mapNotNull { it.creatorHandle?.takeIf(String::isNotBlank) }.toSet().size,
            rewatched = spans.count { it.wasReplayed },
            lateNight =
                spans.count { it.enterAt.atZone(zone).hour < LATE_NIGHT_END_HOUR },
            memories = spans.count { it.memoryId != null },
        )
    }
}

/**
 * Writes the Mirror's "This week" through the hybrid inference layer (`MIRROR_NARRATIVE`). The totals
 * are the user's own habits, so the router keeps them on the phone, except that Boost may send the
 * minimized totals alone. Whatever answers, the deterministic sentence built from the same totals is the
 * fallback, and a model's text is used only when every number in it is one of the totals: a narrative
 * that invents a number is replaced, never shown.
 */
class MirrorNarrator
    @Inject
    constructor(
        private val watchSpans: WatchSpanRepository,
        private val inference: InferenceRunner,
        private val clock: MuninClock,
        @ApplicationContext private val context: Context,
    ) {
        /** The story of the last seven days, or null when nothing was watched in them. */
        suspend fun thisWeek(): WeekStory? {
            val now = clock.now().toEpochMilli()
            val spans = watchSpans.between(now - WEEK_MS, now)
            if (spans.isEmpty()) return null
            val totals = WeekTotals.of(spans)
            val rules = rulesText(totals)
            val outcome =
                inference.run(
                    InferenceRequest(
                        definition = AiTasks.mirrorNarrative,
                        vars = mapOf("totals" to PrivateText.aggregate(totals.lines())),
                        minimized = mapOf("totals" to MinimizedText.totals(totals.asMap())),
                        fallback = { rules },
                    ),
                )
            val model = outcome as? InferenceOutcome.Model
            if (model == null || !usesOnlyNumbers(model.value, totals.numbers())) {
                return WeekStory(rules, AiOutputSource(AiEngine.RULES))
            }
            val receipt = model.receipt
            val engine = receipt.engine ?: AiEngine.GEMMA
            return WeekStory(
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

        private fun rulesText(totals: WeekTotals): String =
            context.getString(
                R.string.mirror_week_rules,
                totals.reels,
                totals.minutes,
                totals.creators,
                totals.rewatched,
                totals.lateNight,
                totals.memories,
            )

        private companion object {
            const val WEEK_MS = 7L * 24 * 60 * 60 * 1000
        }
    }

private val NUMBER = Regex("\\d+")

/** True when every number written in [text] is one of [allowed]. */
internal fun usesOnlyNumbers(
    text: String,
    allowed: Set<Long>,
): Boolean = NUMBER.findAll(text).all { match -> match.value.toLongOrNull()?.let { it in allowed } == true }
