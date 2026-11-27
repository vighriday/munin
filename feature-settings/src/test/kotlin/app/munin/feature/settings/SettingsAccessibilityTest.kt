package app.munin.feature.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.SourceApp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The project's first Compose UI tests, and they are about accessibility.
 *
 * Munin is built ON Android's accessibility service — it reads other apps through the same
 * mechanism a screen reader uses — so shipping an app that a screen-reader user cannot operate would
 * be a pointed failure. Before this there were ZERO Compose UI tests, so nothing caught a switch that
 * announced itself as an unlabelled toggle.
 *
 * These run on the JVM under Robolectric rather than as instrumented tests, so an accessibility
 * regression fails the ordinary build instead of requiring a device that CI does not have.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SettingsAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private var retentionChosen: Int? = null
    private var retentionSet = false
    private var eraseRequested = 0
    private var eraseCancelled = 0
    private var eraseConfirmed = 0
    private var samplesLoaded = 0
    private var samplesRemoved = 0

    private fun content(
        state: SettingsUiState = SettingsUiState(),
        appLockSupported: Boolean = true,
        erase: EraseUiState = EraseUiState(),
        onAppLockChange: (Boolean) -> Unit = {},
        onAppCaptureChange: (SourceApp, Boolean) -> Unit = { _, _ -> },
        samples: SampleReelsUiState = SampleReelsUiState(),
    ) {
        compose.setContent {
            SettingsContent(
                state = state,
                backup = BackupUiState(),
                model = ModelUiState(runsNoModels = true),
                modelOutcome = null,
                appLockSupported = appLockSupported,
                onAppLockChange = onAppLockChange,
                onPersonalContextChange = {},
                onAppCaptureChange = onAppCaptureChange,
                onExport = { _, _ -> },
                onRestore = { _, _ -> },
                onDismissBackupMessage = {},
                onBackupError = {},
                onRetentionChange = {
                    retentionChosen = it
                    retentionSet = true
                },
                erase = erase,
                onRequestErase = { eraseRequested++ },
                onCancelErase = { eraseCancelled++ },
                onConfirmErase = { eraseConfirmed++ },
                onInstallModel = { _, _ -> },
                onPrivacyModeChange = {},
                samples = samples,
                onLoadSamples = { samplesLoaded++ },
                onRemoveSamples = { samplesRemoved++ },
            )
        }
    }

    /**
     * Scroll the settings list to a labelled control and return it. The list is lazy, so an
     * off-screen row is not composed at all — this reaches it the same way a user would, rather than
     * the test asserting only on what happens to be visible at the default window size.
     */
    private fun switchLabelled(label: String): SemanticsNodeInteraction {
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasContentDescription(label))
        return compose.onNodeWithContentDescription(label)
    }

    // --- Sample reels ---

    @Test
    fun `sample reels can be loaded from Settings`() {
        content()
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(SAMPLES_LOAD_TAG))
        compose.onNodeWithText("No sample reels are loaded.").assertExists()
        // Nothing to remove yet, so no removal is offered.
        compose.onNodeWithTag(SAMPLES_REMOVE_TAG).assertDoesNotExist()

        compose.onNodeWithTag(SAMPLES_LOAD_TAG).performClick()

        assertThat(samplesLoaded).isEqualTo(1)
    }

    @Test
    fun `loaded sample reels are counted and can be removed`() {
        content(samples = SampleReelsUiState(count = 43, outcome = SampleOutcome.Loaded(43)))
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(SAMPLES_REMOVE_TAG))
        compose.onNodeWithText("43 sample reels are in your vault.").assertExists()
        compose.onNodeWithText("Added 43 sample reels. Their cards fill in while Munin is open.").assertExists()

        compose.onNodeWithTag(SAMPLES_REMOVE_TAG).performClick()

        assertThat(samplesRemoved).isEqualTo(1)
    }

    @Test
    fun `a failed sample load says so`() {
        content(samples = SampleReelsUiState(outcome = SampleOutcome.LoadFailed))
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(SAMPLES_OUTCOME_TAG))
        compose.onNodeWithText("Couldn't load the sample reels. Try again.").assertExists()
    }

    // --- Retention policy ---

    @Test
    fun `keeping everything is the default and is the selected option`() {
        // The one setting here that deletes data on a timer. It may only ever run because someone
        // chose it, so "off" has to be both the default AND visibly the current state.
        content()
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(RETENTION_FOREVER_TAG))
        compose.onNodeWithTag(RETENTION_FOREVER_TAG).assertIsSelected()
        RETENTION_CHOICES.forEach { days ->
            compose.onNodeWithTag(retentionTag(days)).assertIsNotSelected()
        }
    }

    @Test
    fun `every window says out loud that it deletes`() {
        // A window labelled "90 days" alone reads as how long something is kept, not as a promise to
        // destroy what is older. Each option names the consequence.
        content()
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(retentionTag(90)))
        compose.onNodeWithText("Delete memories older than 90 days").assertExists()
    }

    @Test
    fun `choosing a window reports the number of days`() {
        content()
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(retentionTag(30)))
        compose.onNodeWithTag(retentionTag(30)).performClick()
        assertThat(retentionChosen).isEqualTo(30)
    }

    @Test
    fun `going back to keep-everything clears the policy rather than setting zero`() {
        // Null means "no policy". A zero would be a window of zero days, which would delete
        // everything on the next sweep.
        content(state = SettingsUiState(retentionDays = 90))
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(RETENTION_FOREVER_TAG))
        compose.onNodeWithTag(RETENTION_FOREVER_TAG).performClick()
        assertThat(retentionSet).isTrue()
        assertThat(retentionChosen).isNull()
    }

    @Test
    fun `an armed policy warns that deletion cannot be undone`() {
        content(state = SettingsUiState(retentionDays = 30))
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasText("cannot be undone", substring = true))
        compose.onNodeWithText("cannot be undone", substring = true).assertExists()
    }

    @Test
    fun `no such warning is shown while nothing is being deleted`() {
        // Shown unconditionally it would become wallpaper, and stop being read at the moment it
        // starts to matter.
        content()
        compose.onNodeWithText("cannot be undone", substring = true).assertDoesNotExist()
    }

    // --- Erase everything ---

    @Test
    fun `the way out is offered, and says what it keeps`() {
        // A vault you can fill and back up but never empty is half a promise. The copy also has to
        // say that settings and consent survive, or erasing content looks like it might silently
        // re-open a privacy toggle.
        content()
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(ERASE_ACTION_TAG))
        compose.onNodeWithTag(ERASE_ACTION_TAG).assertIsDisplayed()
        compose.onNodeWithText("settings and consent choices are kept", substring = true).assertExists()
    }

    @Test
    fun `erasing everything is never one tap`() {
        content()
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(ERASE_ACTION_TAG))
        compose.onNodeWithTag(ERASE_ACTION_TAG).performClick()
        assertThat(eraseRequested).isEqualTo(1)
        assertThat(eraseConfirmed).isEqualTo(0)
    }

    @Test
    fun `the confirmation warns that a backup is the only way back`() {
        content(erase = EraseUiState(confirming = true))
        compose.onNodeWithTag(ERASE_DIALOG_TAG).assertExists()
        compose.onNodeWithText("cannot be undone", substring = true).assertExists()
        compose.onNodeWithText("Back up first", substring = true).assertExists()
    }

    @Test
    fun `cancelling erases nothing`() {
        content(erase = EraseUiState(confirming = true))
        compose.onNodeWithTag(ERASE_CANCEL_TAG).performClick()
        assertThat(eraseCancelled).isEqualTo(1)
        assertThat(eraseConfirmed).isEqualTo(0)
    }

    @Test
    fun `confirming erases`() {
        content(erase = EraseUiState(confirming = true))
        compose.onNodeWithTag(ERASE_CONFIRM_TAG).performClick()
        assertThat(eraseConfirmed).isEqualTo(1)
    }

    @Test
    fun `an erase in flight cannot be started twice`() {
        content(erase = EraseUiState(busy = true))
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(ERASE_ACTION_TAG))
        compose.onNodeWithTag(ERASE_ACTION_TAG).assertIsNotEnabled()
    }

    @Test
    fun `a finished erase reports a count, as a plural`() {
        content(erase = EraseUiState(erasedCount = 1))
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(ERASE_DONE_TAG))
        compose.onNodeWithText("Erased 1 memory. Nothing is left on this device.").assertExists()
    }

    @Test
    fun `a failed erase says nothing was removed`() {
        // The database side is one transaction, so a failure genuinely means nothing went. Saying so
        // is the difference between a retry and a user assuming their vault is half-destroyed.
        content(erase = EraseUiState(failed = true))
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasTestTag(ERASE_ERROR_TAG))
        compose.onNodeWithText("Nothing was removed", substring = true).assertExists()
    }

    @Test
    fun `every switch is labelled for a screen reader`() {
        content()
        // A bare Switch announces only "off, switch" — the explaining text sits in a sibling node, so
        // without an explicit label a screen-reader user cannot tell WHICH setting they are toggling.
        switchLabelled("Instagram Reels").assertExists()
        switchLabelled("YouTube Shorts").assertExists()
        switchLabelled("Require unlock to open Munin").assertExists()
        switchLabelled("Allow on-device apps to ask for your context").assertExists()
    }

    @Test
    fun `a labelled switch keeps its toggle role and state`() {
        content(state = SettingsUiState(appLockEnabled = true))
        // Labelling must not be done by clearing semantics: that would strip the ToggleableState and
        // the switch would become un-announceable and un-operable by TalkBack.
        val node = switchLabelled("Require unlock to open Munin")
        node.assertIsOn()
        assertThat(
            node.fetchSemanticsNode().config.contains(SemanticsProperties.ToggleableState),
        ).isTrue()
        assertThat(
            node.fetchSemanticsNode().config.contains(SemanticsActions.OnClick),
        ).isTrue()
    }

    @Test
    fun `switch state reflects the setting`() {
        content(state = SettingsUiState(personalContextEnabled = false))
        switchLabelled("Allow on-device apps to ask for your context").assertIsOff()
    }

    @Test
    fun `a disabled app-lock switch is announced as disabled`() {
        // On a device with no biometric and no screen lock the toggle must be visibly AND semantically
        // disabled, not merely inert — otherwise a screen-reader user is invited to arm a lock they
        // could never satisfy.
        content(appLockSupported = false)
        switchLabelled("Require unlock to open Munin").assertIsNotEnabled()
    }

    @Test
    fun `the reason a setting is unavailable is on screen, not implied`() {
        content(appLockSupported = false)
        val reason =
            "Unavailable — this device has no fingerprint, face unlock, or screen lock set up. " +
                "Add a screen lock in system settings to use this."
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performScrollToNode(hasText(reason))
        compose.onNodeWithText(reason).assertExists()
    }

    @Test
    fun `toggling a per-app switch reports the right app`() {
        var toggled: Pair<SourceApp, Boolean>? = null
        content(onAppCaptureChange = { app, enabled -> toggled = app to enabled })

        switchLabelled("YouTube Shorts").performClick()

        // Enabled by default, so a click turns it OFF — and it must report the app the user actually
        // touched, not a neighbouring row.
        assertThat(toggled).isEqualTo(SourceApp.YOUTUBE_SHORTS to false)
    }

    @Test
    fun `a disabled app renders as off`() {
        content(state = SettingsUiState(disabledApps = setOf(SourceApp.INSTAGRAM_REELS.name)))
        switchLabelled("Instagram Reels").assertIsOff()
        switchLabelled("YouTube Shorts").assertIsOn()
    }
}
