package app.munin.feature.mirror

import androidx.compose.ui.Alignment
import app.munin.core.ui.component.Hairline
import androidx.compose.foundation.layout.PaddingValues
import app.munin.core.ui.component.MuninTopBar
import app.munin.core.ui.theme.MuninTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.model.DwellBucket
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * The Attention Mirror — "what your feed is doing to you". Descriptive, honest
 * aggregates over the attention signals Munin actually records: creator dominance, time-of-day
 * pattern, rewatch rate, late-night share. It deliberately does NOT invent mood or topic charts —
 * topic dominance shows a truthful "needs extraction" state (the under-claim rule).
 */
@Composable
fun MirrorScreen(viewModel: MirrorViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    MirrorContent(state)
}

/** State-hoisted body. `internal` so the accessibility tests can drive every state. */
@Composable
internal fun MirrorContent(state: MirrorUiState) {
    Scaffold(topBar = { MuninTopBar(stringResource(R.string.mirror_title)) }) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(start = 20.dp, end = 20.dp, top = 8.dp)) {
            when (state) {
                MirrorUiState.Loading -> Hint(stringResource(R.string.mirror_loading))
                MirrorUiState.Empty -> Hint(stringResource(R.string.mirror_empty))
                is MirrorUiState.Ready -> ReportBody(state.report)
            }
        }
    }
}

@Composable
private fun ReportBody(report: MirrorReport) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(28.dp),
        contentPadding = PaddingValues(bottom = 40.dp),
        // Lets the accessibility tests reach a metric card the way a user would; a lazy list does
        // not compose what is off screen, so the later cards cannot otherwise be asserted at all.
        modifier = Modifier.testTag(MIRROR_LIST_TAG),
    ) {
        item {
            MetricCard(stringResource(R.string.mirror_window_title)) {
                Stat(stringResource(R.string.mirror_stat_reels_watched), report.spanCount.toString())
                Stat(stringResource(R.string.mirror_stat_total_dwell), formatDuration(report.totalDwellMs))
                Stat(stringResource(R.string.mirror_stat_avg_attention), percent(report.avgAttention))
                Stat(stringResource(R.string.mirror_stat_rewatched), percent(report.replayRate))
                Stat(stringResource(R.string.mirror_stat_ads), percent(report.adRate))
                Stat(stringResource(R.string.mirror_stat_late_night), percent(report.lateNightShare))
                report.peakHour?.let {
                    Stat(
                        stringResource(R.string.mirror_stat_peak_hour),
                        stringResource(R.string.format_hour_of_day, it),
                    )
                }
                Stat(stringResource(R.string.mirror_stat_became_memories), percent(report.knowledgeYieldRate))
            }
        }
        if (report.perAppSplit.isNotEmpty()) {
            item {
                MetricCard(stringResource(R.string.mirror_attention_title)) {
                    report.perAppSplit.entries
                        .sortedByDescending { it.value }
                        .forEach { (app, dwell) -> Stat(app.label(), formatDuration(dwell)) }
                }
            }
        }
        if (report.rabbitHoles.isNotEmpty()) {
            item {
                MetricCard(stringResource(R.string.mirror_rabbit_holes_title)) {
                    report.rabbitHoles.forEach { hole ->
                        Stat(
                            label = stringResource(R.string.mirror_handle, hole.label),
                            value =
                                pluralStringResource(
                                    R.plurals.mirror_in_a_row,
                                    hole.spanCount,
                                    hole.spanCount,
                                    formatDuration(hole.totalDwellMs),
                                ),
                            spokenValue =
                                pluralStringResource(
                                    R.plurals.mirror_in_a_row_spoken,
                                    hole.spanCount,
                                    hole.spanCount,
                                    formatDuration(hole.totalDwellMs),
                                ),
                        )
                    }
                }
            }
        }
        if (report.topCreators.isNotEmpty()) {
            item {
                MetricCard(stringResource(R.string.mirror_creators_title)) {
                    report.topCreators.forEach { c ->
                        Stat(
                            label = stringResource(R.string.mirror_handle, c.handle),
                            value =
                                stringResource(
                                    R.string.mirror_watch_count,
                                    c.watchCount,
                                    formatDuration(c.totalDwellMs),
                                ),
                            spokenValue =
                                pluralStringResource(
                                    R.plurals.mirror_watch_count_spoken,
                                    c.watchCount,
                                    c.watchCount,
                                    formatDuration(c.totalDwellMs),
                                ),
                        )
                    }
                }
            }
        }
        item {
            MetricCard(stringResource(R.string.mirror_dwell_title)) {
                DwellBucket.entries.forEach { bucket ->
                    Stat(bucket.label(), (report.dwellDistribution[bucket] ?: 0).toString())
                }
            }
        }
        item {
            MetricCard(stringResource(R.string.mirror_topics_title)) {
                // Honest gap, not a fabricated chart: topic breakdown needs on-device extraction
                // (not yet running). Shown truthfully rather than faked.
                Text(
                    text = stringResource(R.string.mirror_topics_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MuninTheme.colors.inkFaint,
                )
            }
        }
    }
}

@Composable
private fun MetricCard(
    title: String,
    content: @Composable () -> Unit,
) {
    // A ruled section rather than a card: the numbers carry the page, the frame would only compete.
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hairline()
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            // A real heading, so a screen reader can jump between metric groups instead of
            // wading through every stat in order.
            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp).semantics { heading() },
        )
        content()
    }
}

/**
 * One label/value pair, read as a single unit.
 *
 * Unmerged, a Row of two Texts is two separate stops for a screen reader, so this screen came to
 * around forty stops of alternating labels and bare numbers ("Reels watched", "142", "Total time",
 * "2h 15m"). Losing your place by one swipe attaches every number to the wrong label, and on a
 * screen whose entire purpose is showing someone their own numbers that is worse than no screen.
 */
@Composable
private fun Stat(
    label: String,
    value: String,
    /**
     * The value as it should be SPOKEN, when the printed form leans on symbols. "12× · 30m" is
     * compact and clear on screen and is read out as its punctuation; the two differ only where
     * that is true, so most callers pass nothing.
     */
    spokenValue: String = value,
) {
    val spoken = stringResource(R.string.mirror_stat_description, label, spokenValue)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MuninTheme.colors.inkSoft,
        )
        Text(
            value,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            color = MuninTheme.colors.ink,
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MuninTheme.colors.inkSoft,
    )
}

@Composable
private fun DwellBucket.label(): String =
    stringResource(
        when (this) {
            DwellBucket.SKIPPED -> R.string.mirror_dwell_skipped
            DwellBucket.BRIEF -> R.string.mirror_dwell_brief
            DwellBucket.ENGAGED -> R.string.mirror_dwell_engaged
            DwellBucket.DEEP -> R.string.mirror_dwell_deep
        },
    )

/** Product names stay untranslated; only the "Other" bucket is copy. */
@Composable
private fun app.munin.core.model.SourceApp.label(): String =
    when (this) {
        app.munin.core.model.SourceApp.INSTAGRAM_REELS -> "Instagram Reels"
        app.munin.core.model.SourceApp.TIKTOK -> "TikTok"
        app.munin.core.model.SourceApp.YOUTUBE_SHORTS -> "YouTube Shorts"
        app.munin.core.model.SourceApp.SNAPCHAT_SPOTLIGHT -> "Snapchat Spotlight"
        app.munin.core.model.SourceApp.FACEBOOK_REELS -> "Facebook Reels"
        app.munin.core.model.SourceApp.GENERIC, app.munin.core.model.SourceApp.UNKNOWN ->
            stringResource(R.string.mirror_app_other)
    }

/** A 0..1 rate as a whole-number percentage. The `%` glyph placement is itself locale-dependent. */
@Composable
private fun percent(rate: Float): String = stringResource(R.string.format_percent, (rate * 100).roundToInt())

/**
 * A duration as "2h 15m" / "15m" / "45s". The unit suffixes come from resources — concatenating
 * them in Kotlin is precisely the pattern that cannot be translated.
 */
@Composable
private fun formatDuration(ms: Long): String {
    val totalMinutes = TimeUnit.MILLISECONDS.toMinutes(ms)
    val hours = totalMinutes / MINUTES_PER_HOUR
    val minutes = totalMinutes % MINUTES_PER_HOUR
    return when {
        hours > 0 -> stringResource(R.string.format_duration_hours_minutes, hours, minutes)
        minutes > 0 -> stringResource(R.string.format_duration_minutes, minutes)
        else -> stringResource(R.string.format_duration_seconds, TimeUnit.MILLISECONDS.toSeconds(ms))
    }
}

private const val MINUTES_PER_HOUR = 60

/** Test handle for the metric list. */
internal const val MIRROR_LIST_TAG = "mirror_list"
