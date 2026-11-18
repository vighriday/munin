package app.munin.feature.knowledge.card

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The user's only route to deleting a memory.
 *
 * `RetentionEngine.hardDelete` — a transactional cascade that removes a Memory Object and every
 * dependent row, and writes the deletion to the audit trail — was complete and had **no caller
 * anywhere**. An app whose entire promise is that your data stays yours offered no way to remove any
 * of it. These pin the route, and pin that it cannot be taken by accident.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CardDeletionTest {
    @get:Rule val compose = createComposeRule()

    private var confirmed = 0
    private var cancelled = 0
    private var requested = 0

    private fun content(state: CardUiState) {
        compose.setContent {
            CardContent(
                state = state,
                onOpenSource = {},
                onRequestDelete = { requested++ },
                onCancelDelete = { cancelled++ },
                onConfirmDelete = { confirmed++ },
            )
        }
    }

    private val loaded = CardUiState(loading = false, notFound = true)

    // --- The route exists ---

    @Test
    fun `a loaded memory offers deletion`() {
        content(loaded)
        compose.onNodeWithTag(CARD_DELETE_TAG).assertIsDisplayed()
    }

    @Test
    fun `a memory with no typed card can still be deleted`() {
        // "No card here" is not "nothing to remove": the memory still has a transcript, watch spans
        // and a search-index entry. Hiding the button would strand exactly the records a user is most
        // likely to want gone.
        content(CardUiState(loading = false, card = null, notFound = true))
        compose.onNodeWithTag(CARD_DELETE_TAG).assertExists()
    }

    @Test
    fun `nothing is offered while the card is still loading`() {
        content(CardUiState(loading = true))
        compose.onNodeWithTag(CARD_DELETE_TAG).assertDoesNotExist()
    }

    // --- It cannot be taken by accident ---

    @Test
    fun `deleting is never one tap`() {
        content(loaded)
        compose.onNodeWithTag(CARD_DELETE_TAG).performClick()
        // The button asks; it does not delete.
        assertThat(requested).isEqualTo(1)
        assertThat(confirmed).isEqualTo(0)
    }

    @Test
    fun `the confirmation says what goes and that it cannot be undone`() {
        // A user should not learn afterwards that the transcript and search index went with it, or
        // that a backup taken beforehand was the only way back.
        content(loaded.copy(confirmingDelete = true))
        compose.onNodeWithTag(CARD_DELETE_DIALOG_TAG).assertExists()
        compose.onNodeWithText("cannot be undone", substring = true).assertExists()
        compose.onNodeWithText("transcript", substring = true).assertExists()
        compose.onNodeWithText("backup taken before now", substring = true).assertExists()
    }

    @Test
    fun `confirming deletes and cancelling does not`() {
        content(loaded.copy(confirmingDelete = true))
        compose.onNodeWithTag(CARD_DELETE_CANCEL_TAG).performClick()
        assertThat(cancelled).isEqualTo(1)
        assertThat(confirmed).isEqualTo(0)
    }

    @Test
    fun `the confirm button is the one that deletes`() {
        content(loaded.copy(confirmingDelete = true))
        compose.onNodeWithTag(CARD_DELETE_CONFIRM_TAG).performClick()
        assertThat(confirmed).isEqualTo(1)
    }

    @Test
    fun `a delete in flight cannot be started twice`() {
        content(loaded.copy(deleting = true))
        compose.onNodeWithTag(CARD_DELETE_TAG).assertIsNotEnabled()
    }

    // --- The outcome is stated, not inferred ---

    @Test
    fun `a completed deletion says so instead of leaving a blank screen`() {
        // Navigating away on success would leave the user to infer from a previous screen that the
        // thing they asked for happened.
        content(CardUiState(loading = false, deleted = true))
        compose.onNodeWithTag(CARD_DELETED_TAG).assertIsDisplayed()
        compose.onNodeWithText("gone from this device", substring = true).assertExists()
    }

    @Test
    fun `a deleted memory no longer offers deletion`() {
        content(CardUiState(loading = false, deleted = true))
        compose.onNodeWithTag(CARD_DELETE_TAG).assertDoesNotExist()
    }

    @Test
    fun `a failed deletion says nothing was removed`() {
        // The cascade is one transaction, so a failure genuinely means nothing went. Saying so is the
        // difference between a retry and a user assuming their memory is half-destroyed.
        content(loaded.copy(deleteFailed = true))
        compose.onNodeWithTag(CARD_DELETE_ERROR_TAG).assertIsDisplayed()
        compose.onNodeWithText("Nothing was removed", substring = true).assertExists()
    }

    @Test
    fun `a failure still leaves the memory deletable`() {
        content(loaded.copy(deleteFailed = true))
        compose.onNodeWithTag(CARD_DELETE_TAG).assertIsDisplayed()
        compose.onNodeWithTag(CARD_DELETED_TAG).assertDoesNotExist()
    }
}
