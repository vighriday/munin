package app.munin.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.ui.component.ListRow
import app.munin.core.ui.component.MuninTopBar
import app.munin.core.ui.component.Panel
import app.munin.core.ui.component.PrimaryButton
import app.munin.core.ui.component.QuietButton
import app.munin.core.ui.component.SampleChip
import app.munin.core.ui.component.sampleDescription
import app.munin.core.ui.theme.MuninTheme
import app.munin.vault.CatchUpProgress

@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit,
    onOpenCard: (String) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
    header: @Composable () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    HomeContent(
        state = state,
        header = header,
        onRestoreBackup = onOpenSettings,
        onAcknowledgeFreshVault = viewModel::acknowledgeFreshVault,
        onOpenCard = onOpenCard,
    )
}

/** State-hoisted body. `internal` so the accessibility tests can drive it without a ViewModel. */
@Composable
internal fun HomeContent(
    state: HomeUiState,
    header: @Composable () -> Unit,
    onRestoreBackup: () -> Unit = {},
    onAcknowledgeFreshVault: () -> Unit = {},
    onOpenCard: (String) -> Unit = {},
) {
    Scaffold(
        topBar = { MuninTopBar(stringResource(R.string.home_title)) },
    ) { padding ->
        // ONE scrolling list for the whole screen: the header (capture / consent / debug cards),
        // the briefing, and the recent memories are all items. Previously the header sat in a fixed
        // Column above a LazyColumn, so anything past ~3 header cards overflowed off-screen with no way
        // to scroll to it (the on-device self-check card was unreachable on a shorter display).
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .testTag(HOME_LIST_TAG),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
        ) {
            if (state.freshVault) {
                item { FreshVaultBanner(onRestoreBackup, onAcknowledgeFreshVault, Modifier.padding(bottom = 20.dp)) }
            }
            if (state.catchUp.running && state.catchUp.remaining > 0) {
                item { CatchUpLine(state.catchUp, Modifier.padding(bottom = 20.dp)) }
            }
            item { header() }
            item {
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.home_memories_captured,
                            state.memoryCount,
                            state.memoryCount,
                        ),
                    style = MaterialTheme.typography.headlineLarge,
                    color = MuninTheme.colors.ink,
                    // The screen's own heading. Styling alone is invisible to a screen reader, which
                    // navigates long scrolling content by jumping between headings.
                    modifier = Modifier.padding(top = 12.dp, bottom = 24.dp).semantics { heading() },
                )
            }
            item { BriefingSection(state) }
            item {
                val recent = !state.loading && state.recent.isNotEmpty()
                Text(
                    text =
                        stringResource(
                            when {
                                state.loading -> R.string.home_loading
                                state.recent.isEmpty() -> R.string.home_empty
                                else -> R.string.home_recent
                            },
                        ),
                    style = if (recent) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
                    color = if (recent) MuninTheme.colors.ink else MuninTheme.colors.inkSoft,
                    modifier = Modifier.padding(bottom = 4.dp).testTag(HOME_RECENT_LABEL_TAG),
                )
            }
            items(state.recent, key = { it.id }) { memory ->
                MemoryRow(memory, onOpenCard)
            }
        }
    }
}

/** Live progress of the foreground catch-up, while the cards below fill in. */
@Composable
private fun CatchUpLine(
    progress: CatchUpProgress,
    modifier: Modifier = Modifier,
) {
    // "On this phone" only when an on-device model is doing the reading.
    val plural = if (progress.onThisPhone) R.plurals.home_catch_up_on_phone else R.plurals.home_catch_up
    Column(
        modifier = modifier.testTag(HOME_CATCH_UP_TAG),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = pluralStringResource(plural, progress.remaining, progress.remaining),
            style = MaterialTheme.typography.bodyMedium,
            color = MuninTheme.colors.inkSoft,
        )
        LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth(),
            color = MuninTheme.colors.inkFaint,
            trackColor = MuninTheme.colors.line,
            strokeCap = StrokeCap.Butt,
        )
    }
}

/** Test handle for the catch-up progress line. */
internal const val HOME_CATCH_UP_TAG = "home_catch_up"

/**
 * Shown once after Munin started a fresh vault because the old one's key could no longer be read: says
 * what happened in plain words and points at the backup restore, which is the only way back.
 */
@Composable
private fun FreshVaultBanner(
    onRestoreBackup: () -> Unit,
    onAcknowledge: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Panel(modifier = modifier.testTag(HOME_FRESH_VAULT_BANNER)) {
        Text(
            text = stringResource(R.string.home_fresh_vault_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MuninTheme.colors.inkSoft,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(onClick = onRestoreBackup) { Text(stringResource(R.string.home_fresh_vault_restore)) }
            QuietButton(onClick = onAcknowledge) { Text(stringResource(R.string.home_fresh_vault_ack)) }
        }
    }
}

/**
 * The daily briefing: today's count, one honest Mirror insight, top topics, and a fresh-Cards
 * count. Renders nothing while loading or when there's genuinely nothing to brief — no fabricated copy.
 */
@Composable
private fun BriefingSection(state: HomeUiState) {
    if (state.loading) return
    val hasBriefing = state.todayCount > 0 || state.topTopics.isNotEmpty() || state.freshCards.isNotEmpty()
    if (!hasBriefing) return
    Panel(
        modifier = Modifier.padding(bottom = 32.dp).testTag(HOME_BRIEFING_TAG),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.home_today_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = pluralStringResource(R.plurals.home_today_count, state.todayCount, state.todayCount),
            style = MaterialTheme.typography.bodyLarge,
            color = MuninTheme.colors.ink,
        )
        state.mirrorInsight?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MuninTheme.colors.inkSoft,
            )
        }
        if (state.topTopics.isNotEmpty()) {
            // The middot reads well and is read ALOUD as punctuation, so the spoken version joins
            // with commas instead. Same list, two renderings.
            val spoken = stringResource(R.string.home_top_topics, state.topTopics.joinToString(", "))
            Text(
                text = stringResource(R.string.home_top_topics, state.topTopics.joinToString(" · ")),
                style = MaterialTheme.typography.bodySmall,
                color = MuninTheme.colors.inkFaint,
                modifier = Modifier.semantics { contentDescription = spoken },
            )
        }
        if (state.freshCards.isNotEmpty()) {
            Text(
                text =
                    pluralStringResource(
                        R.plurals.home_fresh_cards,
                        state.freshCards.size,
                        state.freshCards.size,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = MuninTheme.colors.inkFaint,
            )
        }
    }
}

@Composable
private fun MemoryRow(
    memory: MemorySummary,
    onOpenCard: (String) -> Unit,
) {
    // One stop per memory, phrased as a sentence. Unmerged, every memory is two swipe stops and the
    // second one is a bare app name with nothing tying it to the title above it.
    val description =
        if (memory.isSample) {
            sampleDescription(memory.title)
        } else {
            stringResource(R.string.home_memory_description, memory.title, memory.sourceApp)
        }
    ListRow(
        onClick = { onOpenCard(memory.id) },
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        Text(
            text = memory.title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (memory.isSample) {
            SampleChip(modifier = Modifier.padding(top = 4.dp).testTag(HOME_SAMPLE_CHIP_TAG))
        } else {
            Text(
                text = memory.sourceApp,
                style = MaterialTheme.typography.labelMedium,
                color = MuninTheme.colors.inkFaint,
            )
        }
    }
}

// Test handles.
internal const val HOME_LIST_TAG = "home_list"
internal const val HOME_BRIEFING_TAG = "home_briefing"
internal const val HOME_RECENT_LABEL_TAG = "home_recent_label"
internal const val HOME_FRESH_VAULT_BANNER = "home_fresh_vault_banner"
internal const val HOME_SAMPLE_CHIP_TAG = "home_sample_chip"
