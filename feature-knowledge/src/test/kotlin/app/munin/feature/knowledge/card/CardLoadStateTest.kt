package app.munin.feature.knowledge.card

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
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

/** Read failures must be distinguishable from a memory that has no structured card yet. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CardLoadStateTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a failed load announces the problem and offers an explicit retry`() {
        var retried = 0
        compose.setContent {
            CardContent(
                state = CardUiState(loading = false, loadFailed = true),
                onOpenSource = {},
                onRetryLoad = { retried++ },
            )
        }

        compose.onNodeWithTag(CARD_LOAD_ERROR_TAG).assertIsDisplayed()
        compose.onNodeWithText("Could not load this card. Try again.").assertIsDisplayed()
        compose
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertExists()
        compose.onNodeWithText("Nothing structured here yet", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Loading", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(CARD_LOAD_RETRY_TAG).assertHasClickAction().performClick()
        assertThat(retried).isEqualTo(1)
    }

    @Test
    fun `a missing card keeps the ordinary empty state`() {
        compose.setContent {
            CardContent(
                state = CardUiState(loading = false, notFound = true),
                onOpenSource = {},
            )
        }

        compose.onNodeWithText("Nothing structured here yet", substring = true).assertIsDisplayed()
        compose.onNodeWithTag(CARD_LOAD_ERROR_TAG).assertDoesNotExist()
        compose.onNodeWithTag(CARD_LOAD_RETRY_TAG).assertDoesNotExist()
    }

    @Test
    fun `a deleted card never offers a stale load retry`() {
        compose.setContent {
            CardContent(
                state = CardUiState(loading = false, loadFailed = true, deleted = true),
                onOpenSource = {},
            )
        }

        compose.onNodeWithTag(CARD_DELETED_TAG).assertIsDisplayed()
        compose.onNodeWithTag(CARD_LOAD_ERROR_TAG).assertDoesNotExist()
        compose.onNodeWithTag(CARD_LOAD_RETRY_TAG).assertDoesNotExist()
    }

    @Test
    fun `retry is disabled while deletion is pending`() {
        compose.setContent {
            CardContent(
                state = CardUiState(loading = false, loadFailed = true, deleting = true),
                onOpenSource = {},
            )
        }

        compose.onNodeWithTag(CARD_LOAD_RETRY_TAG).assertIsNotEnabled()
    }
}
