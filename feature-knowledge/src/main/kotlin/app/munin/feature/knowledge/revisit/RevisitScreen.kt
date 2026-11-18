package app.munin.feature.knowledge.revisit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.model.MemoryId
import app.munin.feature.knowledge.R
import app.munin.vault.RevisitItem

/**
 * The auto-built Revisit queue (automation T2) — "reels I meant to revisit," populated by Munin from real
 * behavioral signals. Each item shows the honest reason it's here; the user can open it, mark it
 * reviewed, or dismiss it for good. Every action is reversible and shown — Munin acting on its own
 * Vault, never on another app.
 */
@Composable
fun RevisitScreen(
    onOpenCard: (String) -> Unit,
    viewModel: RevisitViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    RevisitContent(
        state = state,
        onOpenCard = onOpenCard,
        onReviewed = viewModel::markReviewed,
        onDismiss = viewModel::dismiss,
    )
}

/** State-hoisted body. `internal` so the accessibility tests can drive it without a ViewModel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RevisitContent(
    state: RevisitUiState,
    onOpenCard: (String) -> Unit,
    onReviewed: (MemoryId) -> Unit,
    onDismiss: (MemoryId) -> Unit,
) {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.revisit_title)) }) }) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            when {
                state.loading -> Hint(stringResource(R.string.revisit_loading))
                state.isEmpty -> Hint(stringResource(R.string.revisit_empty))
                else ->
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.testTag(REVISIT_LIST_TAG),
                    ) {
                        items(state.items, key = { it.memoryId.value }) { item ->
                            RevisitRow(
                                item = item,
                                onOpen = { onOpenCard(item.memoryId.value) },
                                onReviewed = { onReviewed(item.memoryId) },
                                onDismiss = { onDismiss(item.memoryId) },
                            )
                        }
                    }
            }
        }
    }
}

@Composable
private fun RevisitRow(
    item: RevisitItem,
    onOpen: () -> Unit,
    onReviewed: () -> Unit,
    onDismiss: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            item.creator?.let {
                // Format resource rather than Kotlin concatenation, so RTL layouts can place the "@".
                Text(
                    text = stringResource(R.string.knowledge_handle, it),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                item.reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Every button names the item it acts on.
                //
                // Three identically-labelled buttons per row means a screen reader recites "Open,
                // Reviewed, Dismiss, Open, Reviewed, Dismiss…" down the whole queue with nothing
                // saying WHICH memory any of them belongs to. One of the three dismisses a memory
                // from the queue for good, so the ambiguity is not merely awkward — it is how you
                // permanently dismiss the wrong thing.
                ActionButton(
                    label = stringResource(R.string.knowledge_action_open),
                    spoken = stringResource(R.string.revisit_action_open_item, item.title),
                    onClick = onOpen,
                )
                ActionButton(
                    label = stringResource(R.string.revisit_action_reviewed),
                    spoken = stringResource(R.string.revisit_action_reviewed_item, item.title),
                    onClick = onReviewed,
                )
                ActionButton(
                    label = stringResource(R.string.knowledge_action_dismiss),
                    spoken = stringResource(R.string.revisit_action_dismiss_item, item.title),
                    onClick = onDismiss,
                    outlined = true,
                )
            }
        }
    }
}

/** A row action whose visible label stays short while its spoken label names its target. */
@Composable
private fun ActionButton(
    label: String,
    spoken: String,
    onClick: () -> Unit,
    outlined: Boolean = false,
) {
    val modifier = Modifier.semantics { contentDescription = spoken }
    if (outlined) {
        OutlinedButton(onClick = onClick, modifier = modifier) { Text(label) }
    } else {
        TextButton(onClick = onClick, modifier = modifier) { Text(label) }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(REVISIT_STATUS_TAG),
    )
}

// Test handles.
internal const val REVISIT_LIST_TAG = "revisit_list"
internal const val REVISIT_STATUS_TAG = "revisit_status"
