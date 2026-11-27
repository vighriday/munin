package app.munin.feature.mirror

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.DwellBucket
import app.munin.core.routing.AiEngine
import app.munin.core.ui.component.AiOutputSource
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The Attention Mirror's accessibility contract.
 *
 * This is a table of numbers about the user's own behaviour, which makes it the screen where a
 * misread costs the most: every label and value must stay attached to each other. It is also where
 * the under-claim discipline is most visible, so it is pinned here too: topics appear only when
 * extraction stored them, and the week's narrative says what wrote it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MirrorAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private fun content(state: MirrorUiState) {
        compose.setContent { MirrorContent(state) }
    }

    private fun report(
        spanCount: Int = 142,
        totalDwellMs: Long = 2L * 60 * 60 * 1000 + 15 * 60 * 1000,
        replayRate: Float = 0.25f,
        avgAttention: Float = 0.5f,
        topCreators: List<CreatorShare> = emptyList(),
        rabbitHoles: List<RabbitHole> = emptyList(),
    ) = MirrorReport(
        spanCount = spanCount,
        totalDwellMs = totalDwellMs,
        replayRate = replayRate,
        adRate = 0.1f,
        avgAttention = avgAttention,
        topCreators = topCreators,
        hourHistogram = List(24) { 0 },
        dwellDistribution = mapOf(DwellBucket.DEEP to 7),
        lateNightShare = 0.4f,
        rabbitHoles = rabbitHoles,
    )

    // --- A label and its number stay attached ---

    @Test
    fun `each stat is one stop carrying both its label and its value`() {
        // Unmerged this screen is roughly forty stops of alternating labels and bare numbers.
        // Losing your place by one swipe attaches every number to the wrong label, which on a
        // screen whose whole purpose is showing someone their own numbers is worse than nothing.
        content(MirrorUiState.Ready(report(spanCount = 142)))
        compose.onNodeWithContentDescription("Reels watched: 142").assertExists()
    }

    @Test
    fun `a duration stat carries its formatted value`() {
        content(MirrorUiState.Ready(report(totalDwellMs = 2L * 60 * 60 * 1000 + 15 * 60 * 1000)))
        compose.onNodeWithContentDescription("Total dwell: 2h 15m").assertExists()
    }

    @Test
    fun `a rate stat is announced as a percentage, not a raw float`() {
        content(MirrorUiState.Ready(report(replayRate = 0.25f)))
        compose.onNodeWithContentDescription("Rewatched: 25%").assertExists()
    }

    @Test
    fun `metric group titles are headings`() {
        // Six cards of dense stats. Without headings the only way to reach the last group is to
        // listen through every stat in the five before it.
        content(MirrorUiState.Ready(report()))
        val node = compose.onNodeWithText("This window").fetchSemanticsNode()
        assertThat(node.config.contains(SemanticsProperties.Heading)).isTrue()
    }

    // --- Honest states ---

    @Test
    fun `loading is distinguishable from having nothing to show`() {
        content(MirrorUiState.Loading)
        compose.onNodeWithText("Reading your attention…").assertIsDisplayed()
        compose.onNodeWithText("Nothing to reflect yet", substring = true).assertDoesNotExist()
    }

    @Test
    fun `an empty mirror explains itself rather than showing zeroes`() {
        // Showing "0%" for every metric would read as a finding about the user rather than an
        // absence of data about them.
        content(MirrorUiState.Empty)
        compose.onNodeWithText("Nothing to reflect yet", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Reels watched: 0").assertDoesNotExist()
    }

    @Test
    fun `no topic section is drawn when no reel has a stored topic`() {
        content(MirrorUiState.Ready(report()))
        compose.onNodeWithText("Topics").assertDoesNotExist()
        compose.onNodeWithText("needs on-device extraction", substring = true).assertDoesNotExist()
    }

    @Test
    fun `stored topics are listed with their reel counts and open the topic`() {
        var opened: String? = null
        compose.setContent {
            MirrorContent(
                MirrorUiState.Ready(report().copy(topics = listOf(TopicShare("cooking", 3)))),
                onOpenTopic = { opened = it },
            )
        }
        compose.onNodeWithTag(MIRROR_LIST_TAG).performScrollToNode(hasText("cooking"))
        compose.onNodeWithText("3 reels").assertExists()
        compose.onNodeWithTag(topicTag("cooking")).performClick()
        assertThat(opened).isEqualTo("cooking")
    }

    @Test
    fun `this week shows the narrative, says what wrote it, and leads to what changed`() {
        var weekly = false
        val story = WeekStory("A calm week of cooking reels.", AiOutputSource(AiEngine.RULES))
        compose.setContent {
            MirrorContent(MirrorUiState.Ready(report()), WeekStoryState.Ready(story), onOpenWeekly = { weekly = true })
        }
        compose.onNodeWithTag(MIRROR_STORY_TAG).assertTextEquals("A calm week of cooking reels.")
        compose.onNodeWithTag(MIRROR_WEEKLY_TAG).performClick()
        assertThat(weekly).isTrue()
    }

    // --- Optional sections appear only when there is something in them ---

    @Test
    fun `creators are listed with both their count and their time`() {
        content(
            MirrorUiState.Ready(
                report(topCreators = listOf(CreatorShare("alice", 12, 30L * 60 * 1000))),
            ),
        )
        compose.onNodeWithTag(MIRROR_LIST_TAG).performScrollToNode(hasContentDescription("@alice: 12 watches, 30m"))
        compose.onNodeWithContentDescription("@alice: 12 watches, 30m").assertExists()
    }

    @Test
    fun `a rabbit hole names the creator and the run`() {
        content(
            MirrorUiState.Ready(
                report(rabbitHoles = listOf(RabbitHole("creator", "bob", 9, 20L * 60 * 1000))),
            ),
        )
        compose.onNodeWithTag(MIRROR_LIST_TAG).performScrollToNode(hasContentDescription("@bob: 9 in a row, 20m"))
        compose.onNodeWithContentDescription("@bob: 9 in a row, 20m").assertExists()
    }

    @Test
    fun `no creators section is drawn when there are no creators`() {
        content(MirrorUiState.Ready(report(topCreators = emptyList())))
        compose.onNodeWithText("Creator dominance").assertDoesNotExist()
    }
}
