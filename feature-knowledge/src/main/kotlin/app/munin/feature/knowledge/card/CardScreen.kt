package app.munin.feature.knowledge.card

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.model.MemoryId
import app.munin.core.ui.component.DangerButton
import app.munin.core.ui.component.KnowledgeCard
import app.munin.core.ui.component.MuninTopBar
import app.munin.core.ui.component.Panel
import app.munin.core.ui.component.PanelTone
import app.munin.core.ui.component.QuietButton
import app.munin.core.ui.component.SampleChip
import app.munin.core.ui.component.SecondaryButton
import app.munin.core.ui.component.TranslateOffer
import app.munin.core.ui.theme.MuninTheme
import app.munin.feature.knowledge.R

/**
 * Card — a single reel's typed knowledge rendered via the shared [KnowledgeCard] (under-claim
 * discipline lives in that component). Honest states: loading, load failure, not-found (no persisted
 * fields yet), and the Card itself. The source link calls [onOpenSource] with the session the reel was
 * watched in, so it replays that feed at this reel instead of reopening this same card. A memory with no
 * recorded session shows no link.
 *
 * This is also where a memory can be deleted.
 */
@Composable
fun CardScreen(
    onOpenSource: (CardSource) -> Unit,
    viewModel: CardViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    CardContent(
        state = state,
        onOpenSource = onOpenSource,
        onRejectValue = viewModel::rejectValue,
        onRestoreRejected = viewModel::restoreRejected,
        onRequestDelete = viewModel::requestDelete,
        onCancelDelete = viewModel::cancelDelete,
        onConfirmDelete = viewModel::confirmDelete,
        onTranslate = viewModel::translate,
        onRetryLoad = viewModel::retryLoad,
    )
}

/** State-hoisted body. `internal` so the accessibility tests can drive it without a ViewModel. */
@Composable
internal fun CardContent(
    state: CardUiState,
    onOpenSource: (CardSource) -> Unit,
    onRejectValue: (String, String) -> Unit = { _, _ -> },
    onRestoreRejected: () -> Unit = {},
    onRequestDelete: () -> Unit = {},
    onCancelDelete: () -> Unit = {},
    onConfirmDelete: () -> Unit = {},
    onTranslate: () -> Unit = {},
    onRetryLoad: () -> Unit = {},
) {
    Scaffold(topBar = { MuninTopBar(stringResource(R.string.card_title)) }) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // A sample reel says so first, so nobody takes it for something they watched.
            if (state.isSample && !state.deleted) SampleChip(modifier = Modifier.testTag(CARD_SAMPLE_TAG))

            when {
                // Deletion is terminal for this screen, so it is checked first: there is no card left
                // to render, and re-showing one would be a lie about what just happened.
                state.deleted -> Hint(stringResource(R.string.card_deleted), CARD_DELETED_TAG)
                state.loading -> Hint(stringResource(R.string.knowledge_loading))
                state.loadFailed ->
                    Panel(
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        tone = PanelTone.DANGER,
                    ) {
                        Text(
                            text = stringResource(R.string.card_load_failed),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MuninTheme.colors.danger,
                            modifier = Modifier.testTag(CARD_LOAD_ERROR_TAG),
                        )
                        SecondaryButton(
                            onClick = onRetryLoad,
                            enabled = !state.deleting,
                            modifier = Modifier.testTag(CARD_LOAD_RETRY_TAG),
                        ) {
                            Text(stringResource(R.string.card_load_retry))
                        }
                    }
                state.card != null ->
                    KnowledgeCard(
                        card = state.card,
                        onOpenSource =
                            state.card.sessionId?.let { session ->
                                { memory: MemoryId -> onOpenSource(CardSource(session.value, memory.value)) }
                            },
                        sourceLabel = stringResource(R.string.card_replay_session),
                        onRejectValue = onRejectValue,
                        translate =
                            state.translatableLanguage?.let {
                                TranslateOffer(state.translating, state.translationUnavailable, onTranslate)
                            },
                    )
                else -> Hint(stringResource(R.string.card_empty))
            }

            if (state.deleting) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = MuninTheme.colors.inkFaint,
                    trackColor = MuninTheme.colors.line,
                    strokeCap = StrokeCap.Butt,
                )
                Hint(stringResource(R.string.card_deleting))
            }

            if (state.rejectedCount > 0) {
                // Reversible, and says how many without putting the rejected values back on screen —
                // re-listing them to pick from would be the opposite of what the user asked for.
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.card_rejected_hidden,
                            state.rejectedCount,
                            state.rejectedCount,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MuninTheme.colors.inkFaint,
                    modifier = Modifier.testTag(CARD_REJECTED_COUNT_TAG),
                )
                QuietButton(onClick = onRestoreRejected, modifier = Modifier.testTag(CARD_RESTORE_TAG)) {
                    Text(stringResource(R.string.card_restore_rejected))
                }
            }

            if (state.deleteFailed) {
                Text(
                    text = stringResource(R.string.card_delete_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MuninTheme.colors.danger,
                    modifier = Modifier.testTag(CARD_DELETE_ERROR_TAG),
                )
            }

            // Offered whenever there is still something to delete. A memory with no typed Card is
            // still a memory — it has a transcript, watch spans and an embedding — so "no card here"
            // must not mean "nothing to remove".
            if (!state.deleted && !state.loading) {
                DangerButton(
                    onClick = onRequestDelete,
                    enabled = !state.deleting,
                    modifier = Modifier.testTag(CARD_DELETE_TAG),
                ) {
                    Text(stringResource(R.string.card_delete))
                }
            }
        }

        if (state.confirmingDelete) {
            // Irreversible, so never one tap. The dialog states exactly what goes and that a backup
            // taken beforehand is the only way back — the user should not discover that afterwards.
            AlertDialog(
                onDismissRequest = onCancelDelete,
                title = { Text(stringResource(R.string.card_delete_confirm_title)) },
                text = { Text(stringResource(R.string.card_delete_confirm_body)) },
                confirmButton = {
                    DangerButton(
                        onClick = onConfirmDelete,
                        modifier = Modifier.testTag(CARD_DELETE_CONFIRM_TAG),
                    ) {
                        Text(stringResource(R.string.card_delete_confirm_action))
                    }
                },
                dismissButton = {
                    QuietButton(onClick = onCancelDelete, modifier = Modifier.testTag(CARD_DELETE_CANCEL_TAG)) {
                        Text(stringResource(R.string.card_delete_cancel))
                    }
                },
                modifier = Modifier.testTag(CARD_DELETE_DIALOG_TAG),
            )
        }
    }
}

@Composable
private fun Hint(
    text: String,
    tag: String? = null,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MuninTheme.colors.inkSoft,
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
    )
}

// Test handles.
internal const val CARD_LOAD_ERROR_TAG = "card_load_error"
internal const val CARD_LOAD_RETRY_TAG = "card_load_retry"
internal const val CARD_DELETE_TAG = "card_delete"
internal const val CARD_DELETE_DIALOG_TAG = "card_delete_dialog"
internal const val CARD_DELETE_CONFIRM_TAG = "card_delete_confirm"
internal const val CARD_DELETE_CANCEL_TAG = "card_delete_cancel"
internal const val CARD_DELETED_TAG = "card_deleted"
internal const val CARD_DELETE_ERROR_TAG = "card_delete_error"
internal const val CARD_REJECTED_COUNT_TAG = "card_rejected_count"
internal const val CARD_RESTORE_TAG = "card_restore"
internal const val CARD_SAMPLE_TAG = "card_sample"

/** Where a card's reel was watched: its viewing session and the memory itself. */
data class CardSource(
    val sessionId: String,
    val memoryId: String,
)
