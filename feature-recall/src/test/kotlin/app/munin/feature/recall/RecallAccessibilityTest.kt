package app.munin.feature.recall

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.CreatorId
import app.munin.core.model.CreatorRef
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.core.model.SensitivityCategory
import app.munin.core.model.SourceApp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * Recall's accessibility contract.
 *
 * Search is where a screen reader is most easily left in silence: focus stays in the query box, the
 * results land somewhere below it, and nothing says they arrived. These pin that every outcome —
 * including the one the user wanted — is announced, and that a result list is navigable rather than
 * a stream of half-sentences.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RecallAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private fun content(state: RecallUiState) {
        compose.setContent { RecallContent(state = state, onQueryChange = {}) }
    }

    private fun hit(
        id: String,
        title: String,
        why: List<String>,
        sensitivity: SensitivityCategory = SensitivityCategory.NONE,
        app: SourceApp = SourceApp.INSTAGRAM_REELS,
    ) = RankedMemory(
        memory =
            MemoryObject(
                id = MemoryId(id),
                sourceApp = app,
                capturedAt = Instant.parse("2026-08-18T00:00:00Z"),
                creator = CreatorRef(CreatorId.new(), title),
                sensitivity = sensitivity,
            ),
        score = 1f,
        why = why,
    )

    // --- Every outcome is announced, success included ---

    @Test
    fun `a successful search announces how many things it found`() {
        // The regression this exists for: the four "nothing to show" states each printed a hint and
        // the RESULTS state printed nothing at all, so the one outcome the user was hoping for was
        // the only one that said nothing.
        content(
            RecallUiState(
                query = "pasta",
                status = RecallUiState.Status.Results,
                results = listOf(hit("m1", "alice", listOf("semantic")), hit("m2", "bob", listOf("lexical"))),
            ),
        )
        compose.onNodeWithText("2 results").assertIsDisplayed()
    }

    @Test
    fun `one result is not announced as one results`() {
        content(
            RecallUiState(
                query = "pasta",
                status = RecallUiState.Status.Results,
                results = listOf(hit("m1", "alice", listOf("semantic"))),
            ),
        )
        // A plural, not string concatenation — the count is grammar, and grammar is not universal.
        compose.onNodeWithText("1 result").assertIsDisplayed()
    }

    @Test
    fun `the status line is a live region so a change is spoken`() {
        // Without this the user types, results arrive, and focus is still in the query box with
        // nothing said. Polite rather than assertive: it must not interrupt them mid-word.
        content(RecallUiState(query = "pasta", status = RecallUiState.Status.Searching))
        val node = compose.onNodeWithTag(RECALL_STATUS_TAG).fetchSemanticsNode()
        assertThat(node.config.contains(SemanticsProperties.LiveRegion)).isTrue()
    }

    @Test
    fun `an empty search says so, naming what was searched for`() {
        content(RecallUiState(query = "pasta", status = RecallUiState.Status.Empty))
        compose.onNodeWithText("No matches for \"pasta\".").assertIsDisplayed()
    }

    @Test
    fun `a failed search is distinguishable from an empty one`() {
        // A search error must never be silently indistinguishable from "no matches",
        // which would read as "you never watched that" when the truth is "we could not look".
        content(RecallUiState(query = "pasta", status = RecallUiState.Status.Failed))
        compose.onNodeWithText("Search hit a problem", substring = true).assertIsDisplayed()
        compose.onNodeWithText("No matches", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the idle state invites a search rather than showing an empty void`() {
        content(RecallUiState())
        compose.onNodeWithText("Type to search", substring = true).assertIsDisplayed()
    }

    // --- The result list is navigable ---

    @Test
    fun `a result opens its own memory card`() {
        var opened: String? = null
        compose.setContent {
            RecallContent(
                state =
                    RecallUiState(
                        query = "pasta",
                        status = RecallUiState.Status.Results,
                        results = listOf(hit("m1", "alice", emptyList()), hit("m2", "bob", emptyList())),
                    ),
                onQueryChange = {},
                onOpenCard = { opened = it },
            )
        }
        compose.onNodeWithContentDescription("bob").assertHasClickAction().performClick()
        assertThat(opened).isEqualTo("m2")
    }

    @Test
    fun `a typed search opens a sensitive card only when selected`() {
        var opened: String? = null
        compose.setContent {
            RecallContent(
                state =
                    RecallUiState(
                        query = "diabetes",
                        status = RecallUiState.Status.Results,
                        results =
                            listOf(
                                hit("m1", "alice", emptyList()),
                                hit("health-memory", "health_creator", emptyList(), SensitivityCategory.HEALTH),
                            ),
                    ),
                onQueryChange = {},
                onOpenCard = { opened = it },
            )
        }
        val selected = compose.onNodeWithContentDescription("health_creator").assertIsDisplayed().assertHasClickAction()
        compose.runOnIdle { assertThat(opened).isNull() }
        selected.performClick()
        compose.runOnIdle { assertThat(opened).isEqualTo("health-memory") }
    }

    @Test
    fun `each result is one stop, read as a sentence`() {
        content(
            RecallUiState(
                query = "pasta",
                status = RecallUiState.Status.Results,
                results = listOf(hit("m1", "alice", listOf("semantic", "lexical"))),
            ),
        )
        // Unmerged, a card is two stops and the "·" between match reasons is read out as
        // punctuation — twenty results become forty stops of half-sentences.
        compose.onNodeWithContentDescription("alice. Matched on semantic, lexical.").assertExists()
    }

    @Test
    fun `a sample reel result carries the Sample chip and is read as a sample`() {
        content(
            RecallUiState(
                query = "dal",
                status = RecallUiState.Status.Results,
                results =
                    listOf(
                        hit("m1", "saffron", listOf("lexical"), app = SourceApp.SAMPLE),
                        hit("m2", "alice", listOf("lexical")),
                    ),
            ),
        )
        compose.onNodeWithContentDescription("Sample reel. saffron. Matched on lexical.").assertExists()
        compose.onNodeWithContentDescription("alice. Matched on lexical.").assertExists()
        assertThat(compose.onAllNodesWithTag(RECALL_SAMPLE_CHIP_TAG, useUnmergedTree = true).fetchSemanticsNodes())
            .hasSize(1)
    }

    @Test
    fun `a result with no stated reason is still readable`() {
        content(
            RecallUiState(
                query = "pasta",
                status = RecallUiState.Status.Results,
                results = listOf(hit("m1", "alice", emptyList())),
            ),
        )
        // Rather than "alice. Matched on ." — the sentence has to survive an empty list.
        compose.onNodeWithContentDescription("alice").assertExists()
    }

    @Test
    fun `the search field is labelled`() {
        content(RecallUiState())
        compose.onNodeWithText("Search your memories").assertExists()
    }

    @Test
    fun `no result list is drawn when there is nothing to list`() {
        content(RecallUiState(query = "pasta", status = RecallUiState.Status.Empty))
        compose.onNodeWithTag(RECALL_RESULTS_TAG).assertDoesNotExist()
    }
}
