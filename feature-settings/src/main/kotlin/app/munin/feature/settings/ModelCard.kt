package app.munin.feature.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.munin.core.ml.provision.InstallOutcome
import app.munin.core.ml.provision.ModelStatus

/**
 * Installing the on-device AI model from a file the user supplies.
 *
 * Munin holds no network permission, so it cannot fetch its own model — that restriction is exactly
 * what lets it promise nothing leaves the phone. Rather than weaken it, the user downloads the file
 * themselves and hands it over through the system picker. The bytes are verified on the way in, so a
 * hand-supplied file gets no weaker treatment than one we fetched.
 *
 * A device whose tier runs no model is told so plainly, instead of being invited to sideload something
 * that would never load.
 */
@Composable
internal fun ModelCard(
    state: ModelUiState,
    outcome: InstallOutcome?,
    onInstall: (String, Uri) -> Unit,
) {
    // Which model the picker is currently choosing a file for. Saveable, not merely remembered: the
    // picker is a separate activity, so folding a foldable, rotating, or a low-memory kill recreates
    // Munin while it is open. The launcher still delivers the file afterwards, and a forgotten target
    // would drop it on the floor — the user picks a file and nothing at all happens.
    var pendingFileName by rememberSaveable { mutableStateOf<String?>(null) }
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val target = pendingFileName
            if (uri != null && target != null) onInstall(target, uri)
            pendingFileName = null
        }

    SettingsCard(stringResource(R.string.model_title)) {
        if (state.runsNoModels) {
            // Honest, and not an apology: the lightweight mode is a real mode, not a failure.
            Body(stringResource(R.string.model_not_needed))
            return@SettingsCard
        }

        Body(stringResource(R.string.model_why))

        state.models.forEach { model ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = model.fileName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Body(stringResource(model.status.labelRes()))
                }
                OutlinedButton(
                    enabled = !state.busy,
                    onClick = {
                        pendingFileName = model.fileName
                        // Any type: a `.task` file has no registered MIME type, so restricting the
                        // picker would hide the very file the user just downloaded.
                        pick.launch(arrayOf("*/*"))
                    },
                ) {
                    Text(stringResource(R.string.model_action_install))
                }
            }
        }

        if (state.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        outcome?.let {
            Text(
                text = stringResource(it.messageRes()),
                style = MaterialTheme.typography.bodyMedium,
                color =
                    if (it == InstallOutcome.INSTALLED) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.error
                    },
            )
        }
    }
}

private fun ModelStatus.labelRes(): Int =
    when (this) {
        ModelStatus.READY -> R.string.model_status_ready
        ModelStatus.ABSENT -> R.string.model_status_absent
        ModelStatus.CORRUPT -> R.string.model_status_corrupt
    }

private fun InstallOutcome.messageRes(): Int =
    when (this) {
        InstallOutcome.INSTALLED -> R.string.model_installed
        InstallOutcome.REJECTED -> R.string.model_rejected
        InstallOutcome.UNREADABLE -> R.string.model_unreadable
        InstallOutcome.NOT_NEEDED -> R.string.model_not_for_this_device
    }
