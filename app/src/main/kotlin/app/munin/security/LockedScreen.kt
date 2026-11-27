package app.munin.security

import app.munin.core.ui.component.PrimaryButton
import app.munin.core.ui.theme.MuninTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.munin.R

/**
 * The app-lock gate screen shown while the vault is locked. Renders NO vault content — it is the only
 * thing composed until authentication succeeds. Offers the unlock action, or an honest message when the
 * device has no biometric/credential enrolled (so the user isn't stuck behind a prompt that can't run).
 */
@Composable
fun LockedScreen(
    canAuthenticate: Boolean,
    onUnlockClick: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.lock_title),
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text =
                stringResource(
                    if (canAuthenticate) R.string.lock_body_can_unlock else R.string.lock_body_no_credential,
                ),
            style = MaterialTheme.typography.bodyMedium,
            color = MuninTheme.colors.inkSoft,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
        )
        if (canAuthenticate) {
            PrimaryButton(onClick = onUnlockClick) { Text(stringResource(R.string.lock_action_unlock)) }
        }
    }
}
