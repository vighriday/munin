package app.munin.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.munin.core.ai.firebase.CloudStatus
import app.munin.core.routing.PrivacyMode
import app.munin.core.ui.theme.MuninShape
import app.munin.core.ui.theme.MuninTheme

/**
 * How far AI requests may reach: Sealed, Balanced or Boost. Each choice says in one line what it lets
 * leave the phone, the status line says whether the cloud is usable right now, and the terms of the
 * free cloud tier are stated where the choice is made. The mode is enforced in code, not by this card:
 * in Sealed mode the Firebase bootstrap creates no cloud app and Remote Config is never contacted.
 */
@Composable
internal fun PrivacyModeCard(
    mode: PrivacyMode,
    cloudStatus: CloudStatus,
    onSelect: (PrivacyMode) -> Unit,
    /** Opens Flights, the record of what left the phone. Null hides the link. */
    onOpenFlights: (() -> Unit)? = null,
) {
    SettingsCard(stringResource(R.string.privacy_mode_title)) {
        Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PrivacyMode.entries.forEach { option ->
                ModeRow(mode = option, selected = option == mode, onSelect = { onSelect(option) })
            }
        }
        Text(
            text = cloudStatus.label(),
            style = MaterialTheme.typography.labelLarge,
            color = MuninTheme.colors.ink,
            modifier = Modifier.padding(top = 4.dp).testTag(CLOUD_STATUS_TAG),
        )
        Body(stringResource(R.string.privacy_mode_terms))
        if (onOpenFlights != null) {
            Body(stringResource(R.string.flights_open_from_settings_body))
            OutlinedButton(onClick = onOpenFlights, modifier = Modifier.testTag(OPEN_FLIGHTS_TAG)) {
                Text(stringResource(R.string.flights_open_from_settings))
            }
        }
    }
}

/** The whole row is the radio target and carries the radio semantics; the button only draws the state. */
@Composable
private fun ModeRow(
    mode: PrivacyMode,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    // A framed choice, as on the web: the chosen mode sits on the well with an ink frame.
    val colors = MuninTheme.colors
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MuninShape.control)
                .background(if (selected) colors.well else colors.surface)
                .border(1.dp, if (selected) colors.ink else colors.line, MuninShape.control)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(10.dp))
        Column(modifier = Modifier.weight(1f).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = stringResource(mode.titleRes()), style = MaterialTheme.typography.titleSmall)
            Body(stringResource(mode.bodyRes()))
        }
    }
}

@Composable
private fun CloudStatus.label(): String =
    when (this) {
        CloudStatus.NotConfigured -> stringResource(R.string.cloud_status_not_configured)
        CloudStatus.OffInSealedMode -> stringResource(R.string.cloud_status_sealed)
        CloudStatus.SwitchedOffRemotely -> stringResource(R.string.cloud_status_switched_off)
        is CloudStatus.Ready -> stringResource(R.string.cloud_status_ready, model)
    }

@StringRes
private fun PrivacyMode.titleRes(): Int =
    when (this) {
        PrivacyMode.SEALED -> R.string.privacy_mode_sealed_title
        PrivacyMode.BALANCED -> R.string.privacy_mode_balanced_title
        PrivacyMode.BOOST -> R.string.privacy_mode_boost_title
    }

@StringRes
private fun PrivacyMode.bodyRes(): Int =
    when (this) {
        PrivacyMode.SEALED -> R.string.privacy_mode_sealed_body
        PrivacyMode.BALANCED -> R.string.privacy_mode_balanced_body
        PrivacyMode.BOOST -> R.string.privacy_mode_boost_body
    }

/** Test handle for the link to Flights. */
internal const val OPEN_FLIGHTS_TAG = "open_flights"

/** Test handle for the cloud status line. */
internal const val CLOUD_STATUS_TAG = "cloud_status"
