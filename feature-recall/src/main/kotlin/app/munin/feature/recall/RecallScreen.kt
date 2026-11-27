package app.munin.feature.recall

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.model.SourceApp
import app.munin.core.ui.component.SampleChip
import app.munin.core.ui.component.sampleDescription

/**
 * Recall — search over the Vault. A query box + a
 * ranked result list read live from the index. Honest states: idle (prompt), searching,
 * empty (no hits), results. Selecting a result opens its memory card through the app's nav host.
 */
@Composable
fun RecallScreen(
    onOpenCard: (String) -> Unit,
    viewModel: RecallViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    RecallContent(state, viewModel::onQueryChange, onOpenCard)
}

/** State-hoisted body. `internal` so the accessibility tests can drive every status. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecallContent(
    state: RecallUiState,
    onQueryChange: (String) -> Unit,
    onOpenCard: (String) -> Unit = {},
) {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.recall_title)) }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth().testTag(RECALL_QUERY_TAG),
                label = { Text(stringResource(R.string.recall_search_label)) },
                singleLine = true,
            )

            // ONE status line for every state, including success.
            //
            // Search is the surface where a screen reader is most easily left in silence: the query
            // box keeps focus, the results appear somewhere below it, and nothing says so. Previously
            // the four non-result states each printed a hint and the RESULTS state printed nothing at
            // all — so the one outcome the user was hoping for was the one that announced nothing.
            // Now every state resolves to a sentence in the same live region, and finding N things
            // says so out loud.
            Status(
                text =
                    when (state.status) {
                        RecallUiState.Status.Idle -> stringResource(R.string.recall_hint_idle)
                        RecallUiState.Status.Searching -> stringResource(R.string.recall_searching)
                        RecallUiState.Status.Empty -> stringResource(R.string.recall_empty, state.query)
                        RecallUiState.Status.Failed -> stringResource(R.string.recall_failed)
                        RecallUiState.Status.Results ->
                            pluralStringResource(
                                R.plurals.recall_results_count,
                                state.results.size,
                                state.results.size,
                            )
                    },
            )

            if (state.status == RecallUiState.Status.Results) {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.testTag(RECALL_RESULTS_TAG),
                ) {
                    items(state.results, key = { it.memory.id.value }) { ResultRow(it, onOpenCard) }
                }
            }
        }
    }
}

@Composable
private fun ResultRow(
    hit: RankedMemory,
    onOpenCard: (String) -> Unit,
) {
    val title = titleOf(hit) ?: stringResource(R.string.recall_untitled)
    val reasons = hit.why.filter { it.isNotBlank() }
    // One swipe stop per result, phrased as a sentence. Unmerged, each card is two stops and the
    // "·" separator between match reasons is read out as punctuation, so a list of twenty results
    // becomes forty stops of half-sentences.
    val isSample = hit.memory.sourceApp == SourceApp.SAMPLE
    val described =
        if (reasons.isEmpty()) {
            title
        } else {
            stringResource(R.string.recall_result_description, title, reasons.joinToString(", "))
        }
    val description = if (isSample) sampleDescription(described) else described

    Card(
        onClick = { onOpenCard(hit.memory.id.value) },
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = reasons.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (isSample) SampleChip(modifier = Modifier.testTag(RECALL_SAMPLE_CHIP_TAG))
        }
    }
}

/** The best available title, or null when the memory has no text to show (caller supplies the copy). */
private fun titleOf(hit: RankedMemory): String? {
    val m = hit.memory
    return m.summary?.value ?: m.topic?.value ?: m.creator?.handle
}

/**
 * The single status line. A polite live region, so a change is announced when the user is looking
 * elsewhere (typically still in the query box) without interrupting them mid-word.
 */
@Composable
private fun Status(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier =
            Modifier
                .testTag(RECALL_STATUS_TAG)
                .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

// Test handles.
internal const val RECALL_QUERY_TAG = "recall_query"
internal const val RECALL_STATUS_TAG = "recall_status"
internal const val RECALL_RESULTS_TAG = "recall_results"
internal const val RECALL_SAMPLE_CHIP_TAG = "recall_sample_chip"
