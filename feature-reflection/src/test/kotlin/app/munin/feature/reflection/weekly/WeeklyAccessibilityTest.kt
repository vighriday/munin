package app.munin.feature.reflection.weekly

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.feature.reflection.WeeklyComparison
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * "What Changed This Week" — its accessibility contract and its honest states.
 *
 * This screen makes claims about the user's own behaviour week over week, so most of what is worth
 * pinning here is not markup: that it never states a comparison it could not compute, and that it
 * never presents a truncated list as if it were the whole answer.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WeeklyAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private fun content(state: WeeklyUiState) {
        compose.setContent { WeeklyContent(state) }
    }

    private fun comparison(
        watchTimeDeltaMs: Long = 0,
        reelCountDelta: Int = 0,
        newCreators: List<String> = emptyList(),
        droppedCreators: List<String> = emptyList(),
    ) = WeeklyComparison(
        thisWeekMs = 0,
        lastWeekMs = 0,
        watchTimeDeltaMs = watchTimeDeltaMs,
        reelCountDelta = reelCountDelta,
        newCreators = newCreators,
        droppedCreators = droppedCreators,
    )

    private fun ready(c: WeeklyComparison) = WeeklyUiState(loading = false, comparison = c)

    // --- Honest states ---

    @Test
    fun `a failed comparison says so instead of loading forever`() {
        // The bug this exists for: nothing set a failure state, so a read that threw left `loading`
        // true and the screen sat on "Comparing your weeks…" indefinitely. That reads to the user as
        // their history being missing rather than momentarily unreadable.
        content(WeeklyUiState(loading = false, failed = true))
        compose.onNodeWithText("Could not compare your weeks", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Comparing your weeks…").assertDoesNotExist()
    }

    @Test
    fun `the screen is never blank`() {
        // A `when` over four independent fields has a hole in it, and a hole here is an empty page
        // with no explanation. Nothing produces this state today; the branch exists so that if
        // something ever does, the user gets a sentence rather than nothing.
        content(WeeklyUiState(loading = false))
        compose.onNodeWithTag(WEEKLY_STATUS_TAG).assertIsDisplayed()
    }

    @Test
    fun `too little history is explained, not shown as a zero week`() {
        content(WeeklyUiState(loading = false, insufficientHistory = true))
        compose.onNodeWithText("Two weeks of history", substring = true).assertIsDisplayed()
    }

    @Test
    fun `loading is distinguishable from failure`() {
        content(WeeklyUiState(loading = true))
        compose.onNodeWithText("Comparing your weeks…").assertIsDisplayed()
        compose.onNodeWithText("Could not compare", substring = true).assertDoesNotExist()
    }

    // --- Complete sentences, not assembled fragments ---

    @Test
    fun `watching more and watching less are separate complete sentences`() {
        // Swapping a "more"/"less" fragment into one template cannot be translated: word order and
        // agreement differ by language.
        content(ready(comparison(watchTimeDeltaMs = 12L * 60 * 1000)))
        compose.onNodeWithText("You watched 12 minutes more than last week.").assertIsDisplayed()
    }

    @Test
    fun `an unchanged reel count is its own sentence rather than a zero`() {
        content(ready(comparison(reelCountDelta = 0)))
        compose.onNodeWithText("The same number of reels as last week.").assertIsDisplayed()
    }

    @Test
    fun `fewer reels is phrased as fewer, with a positive number`() {
        content(ready(comparison(reelCountDelta = -7)))
        compose.onNodeWithText("7 fewer reels than last week.").assertIsDisplayed()
    }

    // --- Truncation is admitted ---

    @Test
    fun `a capped creator list says how many it is holding back`() {
        // Silently showing ten of twenty-five reads as a complete answer.
        content(ready(comparison(newCreators = (1..25).map { "creator$it" })))
        compose.onNodeWithTag(WEEKLY_TAG).performScrollToNode(hasText("Showing the first 10 of 25."))
        compose.onNodeWithText("Showing the first 10 of 25.").assertExists()
    }

    @Test
    fun `a short creator list makes no claim about truncation`() {
        content(ready(comparison(newCreators = listOf("alice", "bob"))))
        compose.onNodeWithText("Showing the first", substring = true).assertDoesNotExist()
        compose.onNodeWithText("@alice").assertExists()
    }

    @Test
    fun `no creator card is drawn when nothing changed`() {
        content(ready(comparison()))
        compose.onNodeWithTag(WEEKLY_NEW_CREATORS_TAG).assertDoesNotExist()
        compose.onNodeWithTag(WEEKLY_DROPPED_CREATORS_TAG).assertDoesNotExist()
    }

    // --- Accessibility of the sections ---

    @Test
    fun `section titles are headings`() {
        content(ready(comparison(newCreators = listOf("alice"))))
        val node = compose.onNodeWithText("Biggest changes").fetchSemanticsNode()
        assertThat(node.config.contains(SemanticsProperties.Heading)).isTrue()
    }
}
