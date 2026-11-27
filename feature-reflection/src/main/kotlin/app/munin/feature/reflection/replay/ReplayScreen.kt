package app.munin.feature.reflection.replay

import app.munin.core.ui.component.SecondaryButton
import app.munin.core.ui.theme.MuninShape
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import app.munin.core.ui.component.MuninTopBar
import app.munin.core.ui.component.QuietButton
import app.munin.core.ui.theme.MuninTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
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
 * Replay Mode — re-scroll a past session as a feed, now annotated. A vertical pager,
 * one reel per page, each with its knowledge overlay. **Frames are deferred (📝):** no keyframe is
 * persisted yet (that arrives with the pixel tier's on-device thumbnail retention), so each page shows
 * the text/metadata overlay with an honest placeholder where the frame will go — never a fake image.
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
@Composable
internal fun ReplayContent(
    state: ReplayUiState,
    onOpenSource: (String) -> Unit,
) {
    Scaffold(topBar = { MuninTopBar(stringResource(R.string.replay_title)) }) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading -> Hint(stringResource(R.string.replay_loading))
                state.failed -> Hint(stringResource(R.string.replay_failed))
                state.isEmpty -> Hint(stringResource(R.string.replay_empty))
                else -> {
                    val pagerState = rememberPagerState(pageCount = { state.pages.size })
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
        // Scrolls, because the content genuinely can be taller than the page: a 220dp frame
        // placeholder plus a takeaway, a caption, and the Open button overflow a short window or a
        // large font scale, and without this the button is simply unreachable with no way to get to
        // it. Same failure the Home header had before it moved into the lazy list.
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Where you are in the session. A pager gives a screen reader no sense of position at all —
        // every page is simply "the screen" — so without this a user has no idea whether they are on
        // the second reel of a session or the last. Useful to everyone, not only to a reader.
        Text(
            text = stringResource(R.string.replay_position, position, total),
            style = MaterialTheme.typography.labelMedium,
            color = MuninTheme.colors.inkFaint,
            modifier =
                Modifier
                    .testTag(REPLAY_POSITION_TAG)
                    .semantics { liveRegion = LiveRegionMode.Polite },
        )

        // Honest frame placeholder — the pixel tier's persisted thumbnail lights this up later (📝).
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .background(MuninTheme.colors.well, MuninShape.panel)
                    .border(1.dp, MuninTheme.colors.line, MuninShape.panel),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                // A resource, not a literal. This was the last hardcoded English sentence left in
                // a consumer surface, and the "▢" it used to carry was read aloud by a
                // screen reader as the name of a box-drawing character.
                text = stringResource(R.string.replay_frame_placeholder),
                style = MaterialTheme.typography.bodySmall,
                color = MuninTheme.colors.inkFaint,
            )
        }
        page.creator?.let {
            // Format resource rather than Kotlin concatenation, so RTL layouts can place the "@".
            Text(
                stringResource(R.string.replay_handle, it),
                style = MaterialTheme.typography.labelLarge,
                color = MuninTheme.colors.inkSoft,
            )
        }
        page.takeaway?.let { Text(it, style = MaterialTheme.typography.headlineSmall) }
        page.caption?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MuninTheme.colors.inkSoft)
        }
        Text(
            text = stringResource(R.string.replay_watched_seconds, (page.dwellMs / 1000).toInt()),
            style = MaterialTheme.typography.labelSmall,
            color = MuninTheme.colors.inkFaint,
        )
        page.memoryId?.let { id ->
            SecondaryButton(onClick = { onOpenSource(id) }) { Text(stringResource(R.string.replay_open)) }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp).testTag(REPLAY_STATUS_TAG),
        style = MaterialTheme.typography.bodyMedium,
        color = MuninTheme.colors.inkSoft,
    )
}

// Test handles.
internal const val REPLAY_PAGER_TAG = "replay_pager"
internal const val REPLAY_POSITION_TAG = "replay_position"
internal const val REPLAY_STATUS_TAG = "replay_status"
