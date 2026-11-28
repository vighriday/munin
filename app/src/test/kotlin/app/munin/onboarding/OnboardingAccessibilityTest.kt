package app.munin.onboarding

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.feature.settings.SampleOutcome
import app.munin.feature.settings.SampleReelsUiState
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Onboarding is the first thing every user sees, it carries the densest and most consequential copy in
 * the app, and it is where the accessibility permission gets explained. An app built ON the
 * accessibility framework failing its own onboarding for a screen-reader user would be a pointed
 * failure, so it gets the same treatment Settings got.
 *
 * These also pin two promises that are easy to break quietly: that nobody is ever trapped in the flow,
 * and that the last step never claims capture will work when the permission is absent.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class OnboardingAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private var finished = false
    private var samplesLoaded = 0

    private fun content(
        granted: Boolean = false,
        samples: SampleReelsUiState = SampleReelsUiState(),
    ) {
        compose.setContent {
            OnboardingContent(
                granted = granted,
                onFinished = { finished = true },
                samples = samples,
                onLoadSamples = { samplesLoaded++ },
            )
        }
    }

    /** Reach a control the way a user would — the flow is one long scrolling column. */
    private fun tap(label: String) {
        compose.onNodeWithTag(ONBOARDING_TAG).performScrollToNode(hasText(label))
        compose.onNodeWithText(label).performClick()
    }

    private fun advanceTo(step: Int) {
        repeat(step) { tap("Next") }
    }

    // --- The flow works ---

    @Test
    fun `every step is reachable and says which one it is`() {
        content()
        compose.onNodeWithText("Step 1 of 4").assertIsDisplayed()
        compose.onNodeWithText("Munin remembers what you watch").assertExists()

        tap("Next")
        compose.onNodeWithText("Step 2 of 4").assertIsDisplayed()
        compose.onNodeWithText("What Munin never reads").assertExists()

        tap("Next")
        compose.onNodeWithText("Step 3 of 4").assertIsDisplayed()
        compose.onNodeWithText("One permission to grant").assertExists()

        tap("Next")
        compose.onNodeWithText("Step 4 of 4").assertIsDisplayed()
        compose.onNodeWithText("You're ready").assertExists()
    }

    @Test
    fun `back returns to the previous step`() {
        content()
        advanceTo(2)
        compose.onNodeWithText("Step 3 of 4").assertIsDisplayed()
        tap("Back")
        compose.onNodeWithText("Step 2 of 4").assertIsDisplayed()
    }

    @Test
    fun `the first step offers no back button to nowhere`() {
        content()
        compose.onNodeWithText("Back").assertDoesNotExist()
    }

    // --- Nobody is trapped ---

    @Test
    fun `every step before the last offers a way out`() {
        // The permission being explained here is the scariest one Android has. A user who decides
        // against it must be able to leave at any point rather than be held at the wall.
        content()
        repeat(3) { step ->
            compose.onNodeWithTag(ONBOARDING_TAG).performScrollToNode(hasText("Skip for now"))
            compose.onNodeWithText("Skip for now").assertExists()
            if (step < 2) tap("Next")
        }
    }

    @Test
    fun `skipping finishes onboarding without granting anything`() {
        content(granted = false)
        tap("Skip for now")
        assertThat(finished).isTrue()
    }

    @Test
    fun `the last step finishes rather than skipping`() {
        content()
        advanceTo(3)
        compose.onNodeWithText("Skip for now").assertDoesNotExist()
        tap("Start using Munin")
        assertThat(finished).isTrue()
    }

    @Test
    fun `the last step offers the sample reels`() {
        content()
        advanceTo(3)
        tap("Try with sample reels")
        assertThat(samplesLoaded).isEqualTo(1)
        // Loading them does not leave onboarding: the person still chooses when to start.
        assertThat(finished).isFalse()
    }

    @Test
    fun `the last step says what loading the sample reels did`() {
        content(samples = SampleReelsUiState(count = 43, outcome = SampleOutcome.Loaded(43)))
        advanceTo(3)
        val loaded = "Added 43 sample reels. Their cards fill in while Munin is open."
        compose.onNodeWithTag(ONBOARDING_TAG).performScrollToNode(hasText(loaded))
        compose.onNodeWithText(loaded).assertExists()
    }

    // --- Honesty: never promise capture that cannot happen ---

    @Test
    fun `without the permission the final step says nothing will be captured`() {
        content(granted = false)
        advanceTo(3)
        compose.onNodeWithTag(
            ONBOARDING_TAG,
        ).performScrollToNode(hasText("Accessibility isn't granted", substring = true))
        compose.onNodeWithText("Accessibility isn't granted", substring = true).assertExists()
    }

    @Test
    fun `with the permission the final step says capture will work`() {
        content(granted = true)
        advanceTo(3)
        compose.onNodeWithText("Open Instagram Reels or YouTube Shorts", substring = true).assertExists()
    }

    @Test
    fun `the grant step reports the permission it actually found`() {
        content(granted = true)
        advanceTo(2)
        compose.onNodeWithText("Permission granted").assertExists()
        compose.onNodeWithText("One permission to grant").assertDoesNotExist()
    }

    // --- Accessibility of the flow itself ---

    @Test
    fun `each step title is a heading a screen reader can jump to`() {
        // Styling a line as `headlineSmall` is invisible to a screen reader. Without a real heading
        // the only way through the longest copy in the app is to listen to every line in order.
        content()
        assertIsHeading("Munin remembers what you watch")
        tap("Next")
        assertIsHeading("What Munin never reads")
        tap("Next")
        assertIsHeading("One permission to grant")
        tap("Next")
        assertIsHeading("You're ready")
    }

    @Test
    fun `the grant heading announces itself when it changes`() {
        // The user leaves for system settings and comes back. A sighted user sees the heading flip;
        // without a live region a screen-reader user is told nothing and cannot tell whether the
        // thing they just went away to do worked.
        content(granted = true)
        advanceTo(2)
        val node = compose.onNodeWithText("Permission granted").fetchSemanticsNode()
        assertThat(node.config.contains(SemanticsProperties.LiveRegion)).isTrue()
    }

    @Test
    fun `the escape hatch for Android 13 restricted settings is offered`() {
        // Sideloaded on Android 13+, the accessibility toggle is greyed out with no explanation, which
        // reads as the app being broken. This is the only place the fix is given.
        content()
        advanceTo(2)
        compose.onNodeWithTag(ONBOARDING_TAG).performScrollToNode(hasText("Open App info"))
        compose.onNodeWithText("Open App info").assertExists()
    }

    private fun assertIsHeading(text: String) {
        compose.onNodeWithTag(ONBOARDING_TAG).performScrollToNode(hasText(text))
        val node = compose.onNodeWithText(text).performScrollTo().fetchSemanticsNode()
        assertThat(node.config.contains(SemanticsProperties.Heading)).isTrue()
    }
}
