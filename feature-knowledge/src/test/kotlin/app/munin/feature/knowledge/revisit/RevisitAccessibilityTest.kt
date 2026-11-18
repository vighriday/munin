package app.munin.feature.knowledge.revisit

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.MemoryId
import app.munin.vault.RevisitItem
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The Revisit queue's accessibility contract.
 *
 * This is the screen where ambiguous labelling stops being an inconvenience and becomes a way to lose
 * data: each row carries three identically-labelled buttons and one of them removes a memory from the
 * queue permanently.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RevisitAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private var opened: String? = null
    private var reviewed: MemoryId? = null
    private var dismissed: MemoryId? = null

    private fun content(state: RevisitUiState) {
        compose.setContent {
            RevisitContent(
                state = state,
                onOpenCard = { opened = it },
                onReviewed = { reviewed = it },
                onDismiss = { dismissed = it },
            )
        }
    }

    private fun item(
        id: String,
        title: String,
        creator: String? = "alice",
    ) = RevisitItem(
        memoryId = MemoryId(id),
        title = title,
        creator = creator,
        reason = "Watched twice, never opened",
        dwellMs = 12_000,
    )

    private fun ready(vararg items: RevisitItem) = RevisitUiState(loading = false, items = items.toList())

    // --- The action that can lose data names its target ---

    @Test
    fun `each row action says which memory it acts on`() {
        // Without this a screen reader recites "Open, Reviewed, Dismiss, Open, Reviewed, Dismiss…"
        // down the whole queue with nothing tying any of them to a memory.
        content(ready(item("m1", "Pasta carbonara")))
        compose.onNodeWithContentDescription("Open Pasta carbonara").assertExists()
        compose.onNodeWithContentDescription("Mark Pasta carbonara reviewed").assertExists()
        compose.onNodeWithContentDescription("Dismiss Pasta carbonara from the queue").assertExists()
    }

    @Test
    fun `dismissing acts on the row it was invoked from, not a neighbour`() {
        // The consequence of the ambiguity above: this is how you permanently dismiss the wrong thing.
        content(ready(item("m1", "Pasta carbonara"), item("m2", "Deadlift setup")))
        compose
            .onNodeWithTag(REVISIT_LIST_TAG)
            .performScrollToNode(hasContentDescription("Dismiss Deadlift setup from the queue"))
        compose.onNodeWithContentDescription("Dismiss Deadlift setup from the queue").performClick()
        assertThat(dismissed).isEqualTo(MemoryId("m2"))
    }

    @Test
    fun `marking reviewed acts on the row it was invoked from`() {
        content(ready(item("m1", "Pasta carbonara"), item("m2", "Deadlift setup")))
        compose.onNodeWithContentDescription("Mark Pasta carbonara reviewed").performClick()
        assertThat(reviewed).isEqualTo(MemoryId("m1"))
    }

    @Test
    fun `opening acts on the row it was invoked from`() {
        content(ready(item("m1", "Pasta carbonara"), item("m2", "Deadlift setup")))
        compose
            .onNodeWithTag(REVISIT_LIST_TAG)
            .performScrollToNode(hasContentDescription("Open Deadlift setup"))
        compose.onNodeWithContentDescription("Open Deadlift setup").performClick()
        assertThat(opened).isEqualTo("m2")
    }

    @Test
    fun `the buttons still read short on screen`() {
        // The spoken label names the target; the visible one must stay a word, or three long labels
        // per row wrap into an unusable column on a narrow phone.
        content(ready(item("m1", "Pasta carbonara")))
        compose.onNodeWithText("Open").assertExists()
        compose.onNodeWithText("Reviewed").assertExists()
        compose.onNodeWithText("Dismiss").assertExists()
    }

    // --- Honest states ---

    @Test
    fun `an empty queue is framed as done, not as a failure`() {
        content(RevisitUiState(loading = false))
        compose.onNodeWithText("Inbox zero", substring = true).assertIsDisplayed()
    }

    @Test
    fun `loading is distinguishable from empty`() {
        content(RevisitUiState(loading = true))
        compose.onNodeWithText("Finding reels worth a second look…").assertIsDisplayed()
        compose.onNodeWithText("Inbox zero", substring = true).assertDoesNotExist()
    }

    @Test
    fun `no list is drawn when there is nothing queued`() {
        content(RevisitUiState(loading = false))
        compose.onNodeWithTag(REVISIT_LIST_TAG).assertDoesNotExist()
    }

    // --- The reason is shown, because the queue is auto-built ---

    @Test
    fun `every item states why Munin put it here`() {
        // The queue is assembled by the app from behavioural signals. An item with no stated reason
        // is the app asserting something about the user with nothing to back it.
        content(ready(item("m1", "Pasta carbonara")))
        compose.onNodeWithText("Watched twice, never opened").assertIsDisplayed()
    }

    @Test
    fun `a handle renders through a format resource`() {
        content(ready(item("m1", "Pasta carbonara", creator = "alice")))
        compose.onNodeWithText("@alice").assertIsDisplayed()
    }

    @Test
    fun `an item with no creator omits the handle rather than showing a bare at sign`() {
        content(ready(item("m1", "Pasta carbonara", creator = null)))
        compose.onNodeWithText("@", substring = true).assertDoesNotExist()
    }
}
