package app.munin.onboarding

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.R
import app.munin.capture.rememberAccessibilityGranted
import app.munin.core.ui.component.PrimaryButton
import app.munin.core.ui.component.QuietButton
import app.munin.core.ui.component.SecondaryButton
import app.munin.core.ui.theme.MuninTheme
import app.munin.feature.settings.SampleReelsOffer
import app.munin.feature.settings.SampleReelsUiState
import app.munin.feature.settings.SampleReelsViewModel

/**
 * First-run onboarding. Before this, a cold install dropped the user straight onto Home
 * and the scariest permission in Android was a bare button into the system Accessibility list, with no
 * rationale and no help — the single biggest adoption blocker.
 *
 * Four steps: what Munin does → what it never reads → grant accessibility (with the Android 13+
 * Restricted Settings escape hatch) → done, where the sample reels are offered so every feature can be
 * tried with nothing captured. The user can reach the app without granting: capture simply
 * stays off, which is the honest state, rather than trapping them behind a permission wall.
 *
 * All copy comes from string resources so this flow — a new user's first impression, and the one
 * screen that must be understood to grant anything — is translatable.
 */
@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
    viewModel: OnboardingViewModel = hiltViewModel(),
    samplesViewModel: SampleReelsViewModel = hiltViewModel(),
) {
    val granted by rememberAccessibilityGranted()
    val samples by samplesViewModel.state.collectAsStateWithLifecycle()
    OnboardingContent(
        granted = granted,
        onFinished = {
            viewModel.complete()
            onFinished()
        },
        samples = samples,
        onLoadSamples = samplesViewModel::load,
    )
}

/**
 * State-hoisted body. `internal` so the accessibility tests can drive all four steps without a
 * ViewModel and without a real accessibility grant, matching the pattern in `SettingsContent`.
 */
@Composable
internal fun OnboardingContent(
    granted: Boolean,
    onFinished: () -> Unit,
    samples: SampleReelsUiState = SampleReelsUiState(),
    onLoadSamples: () -> Unit = {},
) {
    // Saveable: this is a scrolling wall of text a user will rotate or unfold to read more of, and
    // losing the step would restart the explanation from the beginning.
    var step by rememberSaveable { mutableIntStateOf(0) }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .safeDrawingPadding()
                .padding(start = 24.dp, end = 24.dp, top = 32.dp, bottom = 32.dp)
                .testTag(ONBOARDING_TAG),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StepBar(step)
            Text(
                text = stringResource(R.string.onboarding_step, step + 1, STEP_COUNT),
                style = MaterialTheme.typography.labelMedium,
                color = MuninTheme.colors.inkFaint,
            )
        }

        when (step) {
            0 -> WhatItDoes()
            1 -> WhatItNeverReads()
            2 -> GrantAccessibility(granted = granted)
            else -> AllSet(granted = granted, samples = samples, onLoadSamples = onLoadSamples)
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) {
            if (step > 0) {
                SecondaryButton(onClick = { step-- }) { Text(stringResource(R.string.onboarding_action_back)) }
            }
            if (step < STEP_COUNT - 1) {
                PrimaryButton(onClick = { step++ }) { Text(stringResource(R.string.onboarding_action_next)) }
            } else {
                PrimaryButton(onClick = onFinished) { Text(stringResource(R.string.onboarding_action_start)) }
            }
        }

        // An escape hatch at every step: nobody is trapped in onboarding. Skipping leaves capture off,
        // which is the truthful default — it can be granted later from Home or Settings.
        if (step < STEP_COUNT - 1) {
            QuietButton(onClick = onFinished) { Text(stringResource(R.string.onboarding_action_skip)) }
        }
    }
}

@Composable
private fun WhatItDoes() {
    Section(stringResource(R.string.onboarding_what_title)) {
        Body(stringResource(R.string.onboarding_what_body_1))
        Body(stringResource(R.string.onboarding_what_body_2))
    }
}

@Composable
private fun WhatItNeverReads() {
    Section(stringResource(R.string.onboarding_never_title)) {
        Body(stringResource(R.string.onboarding_never_dms))
        Body(stringResource(R.string.onboarding_never_stories))
        Body(stringResource(R.string.onboarding_never_other_apps))
        Body(stringResource(R.string.onboarding_never_no_network))
        Body(stringResource(R.string.onboarding_never_switch_off))
    }
}

@Composable
private fun GrantAccessibility(granted: Boolean) {
    val context = LocalContext.current
    val title =
        if (granted) R.string.onboarding_grant_title_done else R.string.onboarding_grant_title
    // The one heading in this flow that changes on its own. The user leaves for system settings, grants
    // the service, and comes back — a sighted user sees the title flip to "Permission granted", and
    // without a live region a screen-reader user gets nothing at all and cannot tell whether the thing
    // they just went away to do actually worked.
    Section(stringResource(title), announceChanges = true) {
        if (granted) {
            Body(stringResource(R.string.onboarding_grant_done_body))
            return@Section
        }
        Body(stringResource(R.string.onboarding_grant_why))
        Body(stringResource(R.string.onboarding_grant_how))
        PrimaryButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
            Text(stringResource(R.string.onboarding_grant_open_settings))
        }

        // Android 13+ blocks the accessibility toggle for apps installed outside an app store
        // ("Restricted setting"). The toggle appears greyed out with no explanation of the fix, which
        // otherwise looks like the app is simply broken. This is that fix.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Body(stringResource(R.string.onboarding_grant_restricted))
            SecondaryButton(
                onClick = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        ),
                    )
                },
            ) {
                Text(stringResource(R.string.onboarding_grant_open_app_info))
            }
        }
    }
}

@Composable
private fun AllSet(
    granted: Boolean,
    samples: SampleReelsUiState,
    onLoadSamples: () -> Unit,
) {
    Section(stringResource(R.string.onboarding_ready_title)) {
        // Never claim capture will work when the permission is absent.
        Body(
            stringResource(
                if (granted) R.string.onboarding_ready_granted else R.string.onboarding_ready_not_granted,
            ),
        )
        Body(stringResource(R.string.onboarding_ready_where))
    }
    // The last step offers the sample reels, so a phone with nothing to capture can still try everything.
    Section(stringResource(R.string.onboarding_samples_title)) {
        Body(stringResource(R.string.onboarding_samples_body))
        SampleReelsOffer(state = samples, onLoad = onLoadSamples)
    }
}

/**
 * A titled step.
 *
 * The title is marked as a HEADING, not merely styled as one. Screen-reader users navigate long text
 * by jumping between headings; a `headlineSmall` text style is invisible to them, so without this the
 * only way through onboarding — the densest, most consequential copy in the app — is to listen to
 * every line in order.
 *
 * [announceChanges] additionally makes the title a polite live region, for the one step whose heading
 * changes while the user is looking at it.
 */
@Composable
private fun Section(
    title: String,
    announceChanges: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Open on the page rather than boxed: first run is the one place the type gets room, as on the web.
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            modifier =
                Modifier
                    .padding(bottom = 6.dp)
                    .semantics {
                        heading()
                        if (announceChanges) liveRegion = LiveRegionMode.Polite
                    },
            text = title,
            style = MaterialTheme.typography.displaySmall,
        )
        content()
    }
}

@Composable
private fun Body(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge, color = MuninTheme.colors.inkSoft)
}

/** The four steps as rules: the ones behind in ink, this one faint, the rest a hairline. */
@Composable
private fun StepBar(step: Int) {
    val colors = MuninTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        repeat(STEP_COUNT) { i ->
            val tone =
                when {
                    i < step -> colors.ink
                    i == step -> colors.inkFaint
                    else -> colors.line
                }
            Box(Modifier.weight(1f).height(3.dp).background(tone))
        }
    }
}

private const val STEP_COUNT = 4

/** Test handle for the onboarding scroller — the flow is one long scrolling column. */
internal const val ONBOARDING_TAG = "onboarding"
