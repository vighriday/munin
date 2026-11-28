package app.munin.feature.home

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Home's accessibility contract.
 *
 * Home is one long scrolling list — header cards, a count, a briefing, then every recent memory — so
 * it is the screen where heading navigation matters most and where an unmerged row costs the most
 * swipes. These also pin that the screen never invents a briefing it does not have.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HomeAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private fun content(state: HomeUiState) {
        compose.setContent { HomeContent(state = state, header = {}) }
    }

    private fun memory(
        id: String,
        title: String,
        app: String = "Instagram Reels",
    ) = MemorySummary(id = id, title = title, sourceApp = app)

    // --- Heading navigation ---

    @Test
    fun `the memory count is the screen's heading`() {
        // A screen reader moves through a long scroll by jumping between headings. `headlineSmall` is
        // a text style and conveys nothing to it.
        content(HomeUiState(loading = false, memoryCount = 12))
        val node = compose.onNodeWithText("12 memories captured").fetchSemanticsNode()
        assertThat(node.config.contains(SemanticsProperties.Heading)).isTrue()
    }

    @Test
    fun `the briefing has its own heading`() {
        content(HomeUiState(loading = false, memoryCount = 3, todayCount = 2))
        val node = compose.onNodeWithText("Today").fetchSemanticsNode()
        assertThat(node.config.contains(SemanticsProperties.Heading)).isTrue()
    }

    @Test
    fun `counts are plurals, not concatenation`() {
        content(HomeUiState(loading = false, memoryCount = 1, todayCount = 1))
        compose.onNodeWithText("1 memory captured").assertIsDisplayed()
        compose.onNodeWithText("1 reel captured today").assertIsDisplayed()
    }

    // --- The recent list is navigable ---

    @Test
    fun `a recent memory opens the selected card`() {
        var opened: String? = null
        compose.setContent {
            HomeContent(
                state = HomeUiState(loading = false, memoryCount = 1, recent = listOf(memory("m2", "Pasta"))),
                header = {},
                onOpenCard = { opened = it },
            )
        }
        compose.onNodeWithTag(HOME_LIST_TAG).performScrollToNode(hasContentDescription("Pasta. From Instagram Reels."))
        compose.onNodeWithContentDescription("Pasta. From Instagram Reels.").assertHasClickAction().performClick()
        assertThat(opened).isEqualTo("m2")
    }

    @Test
    fun `each memory is one stop, read as a sentence`() {
        content(
            HomeUiState(
                loading = false,
                memoryCount = 1,
                recent = listOf(memory("m1", "Pasta carbonara in 60 seconds")),
            ),
        )
        compose
            .onNodeWithTag(HOME_LIST_TAG)
            .performScrollToNode(hasContentDescription("Pasta carbonara in 60 seconds. From Instagram Reels."))
        compose.onNodeWithContentDescription("Pasta carbonara in 60 seconds. From Instagram Reels.").assertExists()
    }

    @Test
    fun `a sample reel carries the Sample chip and is read as a sample`() {
        content(
            HomeUiState(
                loading = false,
                memoryCount = 1,
                recent = listOf(MemorySummary(id = "m1", title = "Dal tadka", sourceApp = "SAMPLE", isSample = true)),
            ),
        )
        compose.onNodeWithTag(HOME_LIST_TAG).performScrollToNode(hasContentDescription("Sample reel. Dal tadka"))
        compose.onNodeWithContentDescription("Sample reel. Dal tadka").assertExists()
        compose.onNodeWithTag(HOME_SAMPLE_CHIP_TAG, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("SAMPLE", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `top topics are spoken with commas, not middots`() {
        // The middot reads well on screen and is read ALOUD as punctuation between every topic.
        content(
            HomeUiState(
                loading = false,
                memoryCount = 5,
                todayCount = 5,
                topTopics = listOf("pasta", "climbing", "synths"),
            ),
        )
        compose.onNodeWithContentDescription("Top topics: pasta, climbing, synths").assertExists()
    }

    // --- Honest states ---

    @Test
    fun `an empty vault says so and says what to do`() {
        content(HomeUiState(loading = false, memoryCount = 0))
        compose.onNodeWithText("Nothing captured yet", substring = true).assertIsDisplayed()
    }

    @Test
    fun `loading is distinguishable from empty`() {
        // "Loading" and "you have nothing" are very different messages to give someone who just
        // opened the app, and being wrong either way is a lie about their own data.
        content(HomeUiState(loading = true))
        compose.onNodeWithText("Loading your on-device memory…").assertIsDisplayed()
        compose.onNodeWithText("Nothing captured yet", substring = true).assertDoesNotExist()
    }

    @Test
    fun `no briefing is invented when there is nothing to brief`() {
        content(HomeUiState(loading = false, memoryCount = 4))
        compose.onNodeWithTag(HOME_BRIEFING_TAG).assertDoesNotExist()
    }

    @Test
    fun `no briefing is shown while still loading`() {
        // Rendering a briefing from a half-loaded state would show numbers that are about to change.
        content(HomeUiState(loading = true, todayCount = 3, topTopics = listOf("pasta")))
        compose.onNodeWithTag(HOME_BRIEFING_TAG).assertDoesNotExist()
    }

    @Test
    fun `a briefing appears once there is something real to say`() {
        content(HomeUiState(loading = false, memoryCount = 9, todayCount = 3))
        compose.onNodeWithTag(HOME_BRIEFING_TAG).assertExists()
        compose.onNodeWithText("3 reels captured today").assertIsDisplayed()
    }
}
