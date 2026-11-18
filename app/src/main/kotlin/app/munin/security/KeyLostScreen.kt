package app.munin.security

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.munin.R
import app.munin.core.crypto.KeyLossReason

const val KEY_LOST_START_FRESH = "key_lost_start_fresh"

/**
 * Shown when the key that protects the vault can no longer be read on this phone. It explains why, in
 * the terms of what happened, and offers the only way forward: a fresh, empty vault. Starting over
 * deletes the unreadable memories, so it takes a second, explicit tap. Nothing is reset until then.
 */
@Composable
fun KeyLostScreen(
    reason: KeyLossReason,
    onStartFresh: () -> Unit,
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.key_lost_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(reason.explanation()),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp),
        )
        Text(
            text = stringResource(if (confirming) R.string.key_lost_confirm_body else R.string.key_lost_way_forward),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
        )
        Button(
            onClick = { if (confirming) onStartFresh() else confirming = true },
            colors =
                if (confirming) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.buttonColors()
                },
            modifier = Modifier.testTag(KEY_LOST_START_FRESH),
        ) {
            val label = if (confirming) R.string.key_lost_action_confirm else R.string.key_lost_action_start_fresh
            Text(stringResource(label))
        }
    }
}

@StringRes
private fun KeyLossReason.explanation(): Int =
    when (this) {
        KeyLossReason.KEY_INVALIDATED -> R.string.key_lost_reason_invalidated
        KeyLossReason.WRAPPED_KEY_UNREADABLE -> R.string.key_lost_reason_unreadable
        KeyLossReason.WRAPPED_KEY_TRUNCATED -> R.string.key_lost_reason_truncated
        KeyLossReason.KEYSTORE_UNUSABLE -> R.string.key_lost_reason_keystore
    }
