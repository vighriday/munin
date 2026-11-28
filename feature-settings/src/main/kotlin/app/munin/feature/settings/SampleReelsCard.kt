package app.munin.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Settings' sample reels: load them to try every feature without Instagram or YouTube, or remove them
 * with everything made from them.
 */
@Composable
internal fun SampleReelsCard(
    state: SampleReelsUiState,
    onLoad: () -> Unit,
    onRemove: () -> Unit,
) {
    SettingsCard(stringResource(R.string.samples_title)) {
        Body(stringResource(R.string.samples_body))
        Body(
            if (state.count == 0) {
                stringResource(R.string.samples_none)
            } else {
                pluralStringResource(R.plurals.samples_count, state.count, state.count)
            },
        )
        SampleReelsOffer(state = state, onLoad = onLoad, onRemove = onRemove)
    }
}

/**
 * The sample reels' actions and what they did: "Try with sample reels", and "Remove sample reels" when
 * [onRemove] is given and there are some to remove. The last onboarding step shows it without removal.
 */
@Composable
fun SampleReelsOffer(
    state: SampleReelsUiState,
    onLoad: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onLoad,
            enabled = !state.busy,
            modifier = Modifier.testTag(SAMPLES_LOAD_TAG),
        ) {
            Text(stringResource(R.string.samples_load))
        }
        if (onRemove != null && state.count > 0) {
            OutlinedButton(
                onClick = onRemove,
                enabled = !state.busy,
                modifier = Modifier.testTag(SAMPLES_REMOVE_TAG),
            ) {
                Text(stringResource(R.string.samples_remove))
            }
        }
        when (state.work) {
            SampleWork.LOADING -> Working(stringResource(R.string.samples_loading))
            SampleWork.REMOVING -> Working(stringResource(R.string.samples_removing))
            null -> state.outcome?.let { Outcome(it) }
        }
    }
}

@Composable
private fun Working(text: String) {
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    Body(text)
}

@Composable
private fun Outcome(outcome: SampleOutcome) {
    val failed = outcome == SampleOutcome.LoadFailed || outcome == SampleOutcome.RemoveFailed
    val text =
        when (outcome) {
            is SampleOutcome.Loaded ->
                if (outcome.added == 0) {
                    stringResource(R.string.samples_already)
                } else {
                    pluralStringResource(R.plurals.samples_loaded, outcome.added, outcome.added)
                }
            is SampleOutcome.Removed ->
                pluralStringResource(
                    R.plurals.samples_removed,
                    outcome.removed,
                    outcome.removed,
                )
            SampleOutcome.LoadFailed -> stringResource(R.string.samples_load_failed)
            SampleOutcome.RemoveFailed -> stringResource(R.string.samples_remove_failed)
        }
    // Spoken when it appears: the person tapped a button and is waiting to hear what it did.
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(SAMPLES_OUTCOME_TAG),
    )
}

// Test handles.
const val SAMPLES_LOAD_TAG = "samples_load"
const val SAMPLES_REMOVE_TAG = "samples_remove"
const val SAMPLES_OUTCOME_TAG = "samples_outcome"
