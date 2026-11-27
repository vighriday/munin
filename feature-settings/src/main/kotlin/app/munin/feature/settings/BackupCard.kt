package app.munin.feature.settings

import app.munin.core.ui.component.muninFieldColors
import app.munin.core.ui.theme.MuninShape
import app.munin.core.ui.component.SecondaryButton
import app.munin.core.ui.component.PrimaryButton
import app.munin.core.ui.theme.MuninTheme
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

/** The minimum passphrase we will seal an archive with. Short passphrases make PBKDF2 pointless. */
private const val MIN_PASSPHRASE = 8

/**
 * Backup / restore. The user picks the file themselves through the system picker, so
 * Munin never chooses a location, and the archive can live wherever they trust — including ordinary
 * cloud storage, because it is useless without the passphrase.
 *
 * The passphrase warning is stated up-front rather than buried: there is no escrow and no recovery
 * path, which is exactly what makes the file safe and also what makes a forgotten passphrase final.
 */
@Composable
internal fun BackupCard(
    state: BackupUiState,
    onExport: (Uri, String) -> Unit,
    onRestore: (Uri, String) -> Unit,
    onDismissMessage: () -> Unit,
    onError: (String) -> Unit,
) {
    // Deliberately `remember` and NOT `rememberSaveable`: saved instance state is written out by the
    // system and can be persisted to disk, so keeping a vault passphrase there would trade a
    // recoverable annoyance for a real leak. Losing it on recreation is the correct behaviour — the
    // launcher callbacks below handle that case explicitly.
    var passphrase by remember { mutableStateOf("") }

    // Both pickers are separate activities, so Munin can be recreated while one is open: folding or
    // unfolding a foldable, rotating, and a low-memory kill all do it, and none of them are unusual.
    // The launcher still delivers its result afterwards, but `passphrase` is back to "" by then.
    // Calling through with it would produce a failure that contradicts what the user did — export
    // reports "a passphrase is required" to someone who typed one, and restore reports "wrong
    // passphrase, or this backup has been altered", which reads as though their archive were corrupt.
    // That message is intentionally ambiguous so it cannot confirm a guess to an attacker, which makes
    // it precisely the wrong thing to show for a state loss of our own making.
    val clearedOnExport = stringResource(R.string.backup_passphrase_cleared_export)
    val clearedOnRestore = stringResource(R.string.backup_passphrase_cleared_restore)

    // The system file picker owns where the archive goes; we only supply a default name.
    val createFile =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(MIME_TYPE)) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            if (passphrase.length < MIN_PASSPHRASE) onError(clearedOnExport) else onExport(uri, passphrase)
        }
    val openFile =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            if (passphrase.isEmpty()) onError(clearedOnRestore) else onRestore(uri, passphrase)
        }

    SettingsCard(stringResource(R.string.backup_title)) {
        Body(stringResource(R.string.backup_why))
        Body(stringResource(R.string.backup_passphrase_warning))

        OutlinedTextField(
            value = passphrase,
            onValueChange = {
                passphrase = it
                if (state.message != null) onDismissMessage()
            },
            label = { Text(stringResource(R.string.backup_passphrase_label)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            supportingText = { Text(stringResource(R.string.backup_passphrase_hint, MIN_PASSPHRASE)) },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
            shape = MuninShape.control,
            colors = muninFieldColors(),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(
                onClick = { createFile.launch(DEFAULT_FILE_NAME) },
                enabled = !state.busy && passphrase.length >= MIN_PASSPHRASE,
            ) {
                Text(stringResource(R.string.backup_action_export))
            }
            SecondaryButton(
                onClick = { openFile.launch(arrayOf("*/*")) },
                enabled = !state.busy && passphrase.isNotEmpty(),
            ) {
                Text(stringResource(R.string.backup_action_restore))
            }
        }

        Body(stringResource(R.string.backup_merge_note))

        if (state.busy) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MuninTheme.colors.ink,
                trackColor = MuninTheme.colors.line,
            )
            Body(stringResource(R.string.backup_working))
        }

        state.message?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color =
                    if (state.isError) {
                        MuninTheme.colors.danger
                    } else {
                        MuninTheme.colors.ink
                    },
            )
        }
    }
}

/** `application/octet-stream` — the archive is opaque encrypted bytes, not a document type. */
private const val MIME_TYPE = "application/octet-stream"
private const val DEFAULT_FILE_NAME = "munin-backup.munin"
