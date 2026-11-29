package app.munin.feature.reflection.replay

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Replay Mode's accessibility contract and honest states.
 *
 * A pager is the control that tells a screen reader least: every page is simply "the screen", with no
 * sense of how many there are or which one you are on. It is also the surface where an unbuilt feature
 * is most tempting to fake, so the absence of any frame or frame promise is pinned.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReplayAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private var opened: String? = null

    private fun content(state: ReplayUiState) {
        compose.setContent { ReplayContent(state) { opened = it } }
    }

    private fun page(
        id: String? = "m1",
        creator: String? = "alice",
        takeaway: String? = "Salt the water first",
        dwellMs: Long = 12_000,
    ) = ReplayPage(memoryId = id, creator = creator, caption = null, takeaway = takeaway, dwellMs = dwellMs)

    private fun ready(vararg pages: ReplayPage) = ReplayUiState(loading = false, pages = pages.toList())

    // --- Honest states ---

    @Test
    fun `a failed load says so instead of loading forever`() {
        // Nothing set a failure state, so a read that threw left `loading` true and the screen sat on
        // "Loading the session…" indefinitely, reading as the session being gone rather than
        // momentarily unreadable.
        content(ReplayUiState(loading = false, failed = true))
        compose.onNodeWithText("Could not load this session", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Loading the session…").assertDoesNotExist()
    }

    @Test
    fun `a failure is not reported as an empty session`() {
        // "Nothing to replay here" would be a claim about the user's history. A failure is a claim
        // about ours, and the two must not be confused.
        content(ReplayUiState(loading = false, failed = true))
        compose.onNodeWithText("Nothing to replay here.").assertDoesNotExist()
    }

    @Test
    fun `a genuinely empty session says so`() {
        content(ReplayUiState(loading = false))
        compose.onNodeWithText("Nothing to replay here.").assertIsDisplayed()
    }

    @Test
    fun `loading is distinguishable from both`() {
        content(ReplayUiState(loading = true))
        compose.onNodeWithText("Loading the session…").assertIsDisplayed()
        compose.onNodeWithTag(REPLAY_PAGER_TAG).assertDoesNotExist()
    }

    // --- Position in the session ---

    @Test
    fun `a page says where it sits in the session`() {
        content(ready(page(), page(id = "m2"), page(id = "m3")))
        compose.onNodeWithTag(REPLAY_POSITION_TAG).assertExists()
        compose.onNodeWithText("1 of 3").assertIsDisplayed()
    }

    @Test
    fun `the position is announced when it changes`() {
        // Swiping between pages otherwise moves a screen-reader user silently: the whole screen
        // changes and nothing says which reel they are now on.
        content(ready(page(), page(id = "m2")))
        val node = compose.onNodeWithTag(REPLAY_POSITION_TAG).fetchSemanticsNode()
        assertThat(node.config.contains(SemanticsProperties.LiveRegion)).isTrue()
    }

    // --- No frame is stored, so none is promised ---

    @Test
    fun `a page promises no frame it does not have`() {
        content(ready(page()))
        compose.onNodeWithText("Frame preview", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the replay opens on the reel the person came from`() {
        content(ready(page(), page(id = "m2")).copy(startPage = 1))
        compose.onNodeWithTag(REPLAY_POSITION_TAG).assertTextEquals("2 of 2")
    }

    // --- The page's content ---

    @Test
    fun `a page shows its creator, takeaway, and dwell`() {
        content(ready(page()))
        compose.onNodeWithText("@alice").assertIsDisplayed()
        compose.onNodeWithText("Salt the water first").assertIsDisplayed()
        compose.onNodeWithText("Watched 12s").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `opening a page reports the memory it belongs to`() {
        content(ready(page(id = "m42")))
        compose.onNodeWithText("Open").performScrollTo().performClick()
        assertThat(opened).isEqualTo("m42")
    }

    @Test
    fun `a page with no memory behind it offers nothing to open`() {
        // A span can exist without an extracted memory. Offering "Open" would lead nowhere.
        content(ready(page(id = null)))
        compose.onNodeWithText("Open").assertDoesNotExist()
    }
}
