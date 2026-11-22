package app.munin.feature.settings

import android.net.Uri
import android.text.format.Formatter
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.munin.core.ai.ondevice.NanoStatus
import app.munin.core.ml.provision.InstallOutcome
import app.munin.core.ml.provision.ModelStatus

/**
 * The on-device AI models. Gemini Nano is managed by Android (AICore): this card shows its state and can
 * ask for the download, which Sealed mode forbids.
 *
 * Other models come from a file the user supplies through the system picker. The bytes are verified on
 * the way in, so a hand-supplied file gets no weaker treatment than a fetched one.
 *
 * A device whose tier runs no model is told so plainly, instead of being invited to sideload something
 * that would never load.
 */
@Composable
internal fun ModelCard(
    state: ModelUiState,
    outcome: InstallOutcome?,
    nano: NanoUiState,
    sealed: Boolean,
    onDownloadNano: () -> Unit,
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
        NanoRow(state = nano, sealed = sealed, onDownload = onDownloadNano)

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

/** Gemini Nano's state, and the one action that state allows. */
@Composable
private fun NanoRow(
    state: NanoUiState,
    sealed: Boolean,
    onDownload: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.nano_name),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = nanoLabel(state, sealed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(NANO_STATUS_TAG),
            )
        }
        if (state.status == NanoStatus.DOWNLOADABLE && !state.downloading && !sealed) {
            OutlinedButton(onClick = onDownload) {
                Text(stringResource(R.string.nano_action_download))
            }
        }
    }
    if (state.downloading) {
        if (state.totalBytes > 0) {
            LinearProgressIndicator(
                progress = { (state.downloadedBytes.toFloat() / state.totalBytes).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
    if (state.failed) {
        Text(
            text = stringResource(R.string.nano_download_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun nanoLabel(
    state: NanoUiState,
    sealed: Boolean,
): String {
    val context = LocalContext.current
    return when {
        state.downloading && state.totalBytes > 0 ->
            stringResource(
                R.string.nano_status_downloading_bytes,
                Formatter.formatShortFileSize(context, state.downloadedBytes),
                Formatter.formatShortFileSize(context, state.totalBytes),
            )
        state.downloading -> stringResource(R.string.nano_status_downloading)
        else ->
            when (state.status) {
                null -> stringResource(R.string.nano_status_checking)
                NanoStatus.READY -> stringResource(R.string.nano_status_ready)
                NanoStatus.DOWNLOADABLE ->
                    stringResource(
                        if (sealed) R.string.nano_status_downloadable_sealed else R.string.nano_status_downloadable,
                    )
                NanoStatus.DOWNLOADING -> stringResource(R.string.nano_status_downloading)
                NanoStatus.EXHAUSTED -> stringResource(R.string.nano_status_exhausted)
                NanoStatus.UNAVAILABLE -> stringResource(R.string.nano_status_unavailable)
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

/** Test handle for Gemini Nano's status line. */
internal const val NANO_STATUS_TAG = "nano_status"
