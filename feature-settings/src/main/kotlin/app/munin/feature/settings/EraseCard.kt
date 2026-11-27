package app.munin.feature.settings

import app.munin.core.ui.component.DangerButton
import app.munin.core.ui.component.SecondaryButton
import app.munin.core.ui.component.QuietButton
import app.munin.core.ui.theme.MuninTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

/**
 * Erase everything — the complement to backup.
 *
 * A vault you can fill and back up but never empty is only half a promise. This is the route out:
 * every memory and everything derived from it, including the encrypted media blobs on disk, removed
 * in one atomic pass.
 *
 * Deliberately NOT a settings switch and never one tap. The copy says what goes, what stays
 * (settings and consent choices — erasing content should not silently re-open a privacy toggle), and
 * that a backup is the only way back, before the confirmation is offered rather than after.
 */
@Composable
internal fun EraseCard(
    state: EraseUiState,
    onRequest: () -> Unit,
) {
    SettingsCard(stringResource(R.string.erase_title)) {
        Body(stringResource(R.string.erase_body))

        DangerButton(
            onClick = onRequest,
            enabled = !state.busy,
            modifier = Modifier.testTag(ERASE_ACTION_TAG),
        ) {
            Text(stringResource(R.string.erase_action))
        }

        if (state.busy) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MuninTheme.colors.ink,
                trackColor = MuninTheme.colors.line,
            )
            Body(stringResource(R.string.erase_working))
        }

        state.erasedCount?.let { count ->
            Text(
                text = pluralStringResource(R.plurals.erase_done, count, count),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(ERASE_DONE_TAG),
            )
        }

        if (state.failed) {
            Text(
                text = stringResource(R.string.erase_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MuninTheme.colors.danger,
                modifier = Modifier.testTag(ERASE_ERROR_TAG),
            )
        }
    }
}

/**
 * The confirmation, hosted OUTSIDE the settings list on purpose.
 *
 * The Erase card is the last item of a `LazyColumn`, which composes only what is on screen. A dialog
 * declared inside that item exists only while the card happens to be scrolled into view, so its
 * lifetime would be tied to the scroll position of the thing that launched it. Hoisting it to the
 * screen makes the confirmation independent of where the list is.
 */
@Composable
internal fun EraseConfirmationDialog(
    state: EraseUiState,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    if (!state.confirming) return
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.erase_confirm_title)) },
        text = { Text(stringResource(R.string.erase_confirm_body)) },
        confirmButton = {
            DangerButton(onClick = onConfirm, modifier = Modifier.testTag(ERASE_CONFIRM_TAG)) {
                Text(stringResource(R.string.erase_confirm_action))
            }
        },
        dismissButton = {
            QuietButton(onClick = onCancel, modifier = Modifier.testTag(ERASE_CANCEL_TAG)) {
                Text(stringResource(R.string.erase_cancel))
            }
        },
        modifier = Modifier.testTag(ERASE_DIALOG_TAG),
    )
}

// Test handles.
internal const val ERASE_ACTION_TAG = "erase_action"
internal const val ERASE_DIALOG_TAG = "erase_dialog"
internal const val ERASE_CONFIRM_TAG = "erase_confirm"
internal const val ERASE_CANCEL_TAG = "erase_cancel"
internal const val ERASE_DONE_TAG = "erase_done"
internal const val ERASE_ERROR_TAG = "erase_error"
