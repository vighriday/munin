package app.munin.feature.reflection.replay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.feature.reflection.R

/**
 * Replay Mode — re-scroll a past session as a feed, now annotated. A vertical pager, one reel per
 * page, each with what Munin kept from it: the creator, the takeaway, the caption and how long it held
 * you. No frame is stored, so a page shows that text and nothing pretends to be the video.
 */
@Composable
fun ReplayScreen(
    onOpenSource: (String) -> Unit,
    viewModel: ReplayViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ReplayContent(state, onOpenSource)
}

/** State-hoisted body. `internal` so the accessibility tests can drive every state. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReplayContent(
    state: ReplayUiState,
    onOpenSource: (String) -> Unit,
) {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.replay_title)) }) }) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading -> Hint(stringResource(R.string.replay_loading))
                state.failed -> Hint(stringResource(R.string.replay_failed))
                state.isEmpty -> Hint(stringResource(R.string.replay_empty))
                else -> {
                    // Opens on the reel the person came from, when they came from one.
                    val pagerState =
                        rememberPagerState(
                            initialPage = state.startPage.coerceIn(0, state.pages.lastIndex),
                            pageCount = { state.pages.size },
                        )
                    VerticalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize().testTag(REPLAY_PAGER_TAG),
                    ) { page ->
                        ReplayPageView(
                            page = state.pages[page],
                            position = page + 1,
                            total = state.pages.size,
                            onOpenSource = onOpenSource,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplayPageView(
    page: ReplayPage,
    position: Int,
    total: Int,
    onOpenSource: (String) -> Unit,
) {
    Column(
        // Scrolls, because the content genuinely can be taller than the page: a long takeaway and
        // caption plus the Open button overflow a short window or a large font scale, and without this
        // the button is simply unreachable. Same failure the Home header had before it moved into the
        // lazy list.
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Where you are in the session. A pager gives a screen reader no sense of position at all —
        // every page is simply "the screen" — so without this a user has no idea whether they are on
        // the second reel of a session or the last. Useful to everyone, not only to a reader.
        Text(
            text = stringResource(R.string.replay_position, position, total),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier =
                Modifier
                    .testTag(REPLAY_POSITION_TAG)
                    .semantics { liveRegion = LiveRegionMode.Polite },
        )

        page.creator?.let {
            // Format resource rather than Kotlin concatenation, so RTL layouts can place the "@".
            Text(stringResource(R.string.replay_handle, it), style = MaterialTheme.typography.titleMedium)
        }
        page.takeaway?.let { Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium) }
        page.caption?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            text = stringResource(R.string.replay_watched_seconds, (page.dwellMs / 1000).toInt()),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        page.memoryId?.let { id ->
            TextButton(onClick = { onOpenSource(id) }) { Text(stringResource(R.string.replay_open)) }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(16.dp).testTag(REPLAY_STATUS_TAG),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// Test handles.
internal const val REPLAY_PAGER_TAG = "replay_pager"
internal const val REPLAY_POSITION_TAG = "replay_position"
internal const val REPLAY_STATUS_TAG = "replay_status"
