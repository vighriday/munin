package app.munin.feature.settings

import app.munin.core.ui.theme.MuninTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * How long to keep memories.
 *
 * The one setting on this screen that deletes data without asking again, so it is written to be hard
 * to turn on by accident and impossible to misread once on: "Keep everything" is the default and the
 * first option, each window says plainly that older memories are deleted, and the choice sits below
 * Backup so the user has already met the way to keep a copy.
 *
 * Radio buttons rather than a dropdown on purpose — every option, including its consequence, is
 * visible before anything is chosen, instead of hidden behind a control the user must open.
 */
@Composable
internal fun RetentionCard(
    retentionDays: Int?,
    onRetentionChange: (Int?) -> Unit,
) {
    SettingsCard(stringResource(R.string.retention_title)) {
        Body(stringResource(R.string.retention_body))

        RetentionOption(
            label = stringResource(R.string.retention_forever),
            selected = retentionDays == null,
            tag = RETENTION_FOREVER_TAG,
            onSelect = { onRetentionChange(null) },
        )
        RETENTION_CHOICES.forEach { days ->
            RetentionOption(
                label = pluralStringResource(R.plurals.retention_days, days, days),
                selected = retentionDays == days,
                tag = retentionTag(days),
                onSelect = { onRetentionChange(days) },
            )
        }

        if (retentionDays != null) {
            // Shown only when a policy is armed. Saying this unconditionally would train the user to
            // ignore it; saying it here is the last thing they read before leaving the screen.
            Body(stringResource(R.string.retention_active_warning))
        }
    }
}

@Composable
private fun RetentionOption(
    label: String,
    selected: Boolean,
    tag: String,
    onSelect: () -> Unit,
) {
    // `selectable` with Role.RadioButton on the ROW, and the button itself null-handled: this makes
    // the whole row one stop that announces its label and its selected state, rather than a bare
    // radio button followed by unrelated text.
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MuninTheme.colors.ink)
    }
}

/** The offered windows. Deliberately coarse — this is a retention policy, not a scheduler. */
internal val RETENTION_CHOICES = listOf(30, 90, 365)

internal const val RETENTION_FOREVER_TAG = "retention_forever"

internal fun retentionTag(days: Int) = "retention_$days"
