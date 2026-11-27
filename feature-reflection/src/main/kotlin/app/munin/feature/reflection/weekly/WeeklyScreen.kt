package app.munin.feature.reflection.weekly

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.ui.component.ProvenanceChip
import app.munin.feature.reflection.R
import app.munin.feature.reflection.WeeklyComparison
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** "What Changed This Week" — an honest week-over-week diff of recorded attention. */
@Composable
fun WeeklyScreen(viewModel: WeeklyViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    WeeklyContent(state)
}

/** State-hoisted body. `internal` so the accessibility tests can drive every state. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeeklyContent(state: WeeklyUiState) {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.weekly_title)) }) }) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag(WEEKLY_TAG),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val comparison = state.comparison
            when {
                state.loading -> Hint(stringResource(R.string.weekly_loading))
                state.failed -> Hint(stringResource(R.string.weekly_failed))
                state.insufficientHistory -> Hint(stringResource(R.string.weekly_insufficient))
                comparison != null -> {
                    StoryCard(state)
                    ComparisonBody(comparison)
                }
                // No silent blank screen. Nothing produces this today, but a `when` over four
                // independent fields has a hole in it, and a hole here renders an empty page with no
                // explanation of what went wrong.
                else -> Hint(stringResource(R.string.weekly_failed))
            }
        }
    }
}

/** The change in words, with what wrote them. Left out when no words could be written. */
@Composable
private fun StoryCard(state: WeeklyUiState) {
    val story = state.story
    if (story == null && !state.writingStory) return
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(stringResource(R.string.weekly_story_title))
            if (story == null) {
                Text(
                    text = stringResource(R.string.weekly_story_writing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = story.text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag(WEEKLY_STORY_TAG),
                )
                ProvenanceChip(story.source)
            }
        }
    }
}

@Composable
private fun ComparisonBody(c: WeeklyComparison) {
    val deltaMin = TimeUnit.MILLISECONDS.toMinutes(abs(c.watchTimeDeltaMs)).toInt()
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(stringResource(R.string.weekly_biggest_changes))
            // Each direction is a COMPLETE sentence, not a swapped "more"/"less" fragment: word order
            // and agreement differ by language, so a fragment-built sentence cannot be translated.
            Text(
                text =
                    stringResource(
                        if (c.watchTimeDeltaMs >= 0) R.string.weekly_watched_more else R.string.weekly_watched_less,
                        deltaMin,
                    ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text =
                    when {
                        c.reelCountDelta > 0 -> stringResource(R.string.weekly_reels_more, c.reelCountDelta)
                        c.reelCountDelta < 0 -> stringResource(R.string.weekly_reels_fewer, abs(c.reelCountDelta))
                        else -> stringResource(R.string.weekly_reels_same)
                    },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    CreatorCard(stringResource(R.string.weekly_new_creators), c.newCreators, WEEKLY_NEW_CREATORS_TAG)
    CreatorCard(stringResource(R.string.weekly_dropped_creators), c.droppedCreators, WEEKLY_DROPPED_CREATORS_TAG)
}

/**
 * A list of creator handles, capped — and honest about the cap.
 *
 * The list used to `take(10)` silently, so gaining twenty-five creators showed ten and said nothing
 * about the other fifteen. A truncation nobody is told about reads as a complete answer.
 */
@Composable
private fun CreatorCard(
    title: String,
    handles: List<String>,
    tag: String,
) {
    if (handles.isEmpty()) return
    Card(modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionTitle(title)
            handles.take(HANDLE_LIMIT).forEach {
                // The "@" comes from a resource rather than Kotlin concatenation, so an RTL layout
                // can place it correctly — the same reason the Mirror has `mirror_handle`.
                Text(stringResource(R.string.weekly_handle, it), style = MaterialTheme.typography.bodyMedium)
            }
            if (handles.size > HANDLE_LIMIT) {
                Text(
                    text = stringResource(R.string.weekly_creators_truncated, HANDLE_LIMIT, handles.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A card title, marked as a heading so a screen reader can jump between the sections. */
@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(WEEKLY_STATUS_TAG),
    )
}

/** How many handles a card shows before it says how many it is holding back. */
private const val HANDLE_LIMIT = 10

// Test handles.
internal const val WEEKLY_TAG = "weekly"
internal const val WEEKLY_STORY_TAG = "weekly_story"
internal const val WEEKLY_STATUS_TAG = "weekly_status"
internal const val WEEKLY_NEW_CREATORS_TAG = "weekly_new_creators"
internal const val WEEKLY_DROPPED_CREATORS_TAG = "weekly_dropped_creators"
