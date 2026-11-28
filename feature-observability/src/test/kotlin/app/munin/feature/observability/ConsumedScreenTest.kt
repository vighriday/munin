package app.munin.feature.observability

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.AttentionSignals
import app.munin.core.model.DwellBucket
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.vault.CaptureSession
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * The Consumed panel, rendered.
 *
 * This screen lives in the observability module but is not diagnostics — it is "what did I watch",
 * and it was swept into a module-wide translation exclusion because of where its file sits. These
 * pin that it now reads from resources, and that its one interactive control says what it did.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ConsumedScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `an empty panel explains itself rather than showing nothing`() {
        compose.setContent { ConsumedContent(ConsumedUiState()) }

        compose.onNodeWithTag(EMPTY_TAG).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.consumed_empty_title)).assertIsDisplayed()
    }

    @Test
    fun `a reel with neither creator nor caption still has a name`() {
        compose.setContent { ConsumedContent(state(reels = listOf(span("a")))) }

        compose.onNodeWithText(context.getString(R.string.consumed_untitled_reel)).assertIsDisplayed()
    }

    @Test
    fun `the app header counts the reels under it`() {
        compose.setContent { ConsumedContent(state(reels = listOf(span("a"), span("b")))) }

        val header =
            context.resources.getQuantityString(R.plurals.consumed_app_header, 2, SourceApp.INSTAGRAM_REELS.name, 2)
        compose.onNodeWithText(header).assertIsDisplayed()
    }

    @Test
    fun `a sample reel carries the Sample chip and a captured one does not`() {
        val sample = span("a", app = SourceApp.SAMPLE)
        val captured = span("b")
        compose.setContent { ConsumedContent(state(reels = listOf(sample, captured))) }

        compose.onNodeWithTag(sampleChipTag(sample.id.value), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(sampleChipTag(captured.id.value), useUnmergedTree = true).assertDoesNotExist()
    }

    // --- The toggle ---

    @Test
    fun `the newest session starts expanded and says so`() {
        compose.setContent { ConsumedContent(state(reels = listOf(span("a")))) }

        // The header was clickable but announced neither that it was a control nor what state it was
        // in, so a screen-reader user pressed it and was told nothing had changed.
        compose.onNodeWithTag(sessionTag(SESSION_ID)).assert(hasState(R.string.consumed_session_expanded))
    }

    @Test
    fun `collapsing a session changes what the toggle announces`() {
        compose.setContent { ConsumedContent(state(reels = listOf(span("a")))) }

        compose.onNodeWithTag(sessionTag(SESSION_ID)).performClick()

        compose.onNodeWithTag(sessionTag(SESSION_ID)).assert(hasState(R.string.consumed_session_collapsed))
        compose.onNodeWithText(context.getString(R.string.consumed_untitled_reel)).assertDoesNotExist()
    }

    // --- Localization ---

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "es")
    fun `the panel is translated but the dwell bucket stays a token`() {
        compose.setContent { ConsumedContent(state(reels = listOf(span("a")))) }

        val title = context.getString(R.string.consumed_title)
        assertThat(title).isEqualTo("Consumido")
        compose.onNodeWithText(title).assertIsDisplayed()

        // The bucket is an enum name shared with the segmenter and the audit trail. The prose around
        // it is Spanish; the token itself is not, on purpose.
        val stats = context.getString(R.string.consumed_reel_stats, "1s", "brief", "0,50")
        assertThat(stats).startsWith("visto")
        assertThat(stats).contains("brief")
    }

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "es")
    fun `the empty state is translated`() {
        compose.setContent { ConsumedContent(ConsumedUiState()) }

        val empty = context.getString(R.string.consumed_empty_title)
        assertThat(empty).isEqualTo("Aún no hay sesiones")
        compose.onNodeWithText(empty).assertIsDisplayed()
    }

    // --- Fixtures ---

    private fun hasState(resId: Int) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, context.getString(resId))

    @Test
    fun `an open session offers to replay it, and the button replays that session`() {
        var replayed: String? = null
        compose.setContent { ConsumedContent(state(reels = listOf(span("a"))), onReplaySession = { replayed = it }) }

        compose.onNodeWithText(context.getString(R.string.consumed_replay_session)).assertIsDisplayed()
        compose.onNodeWithTag(replayTag(SESSION_ID)).performClick()
        assertThat(replayed).isEqualTo(SESSION_ID)
    }

    private fun state(reels: List<WatchSpan>) =
        ConsumedUiState(
            groups =
                listOf(
                    ConsumedUiState.AppGroup(
                        appName = SourceApp.INSTAGRAM_REELS.name,
                        sessions =
                            listOf(
                                ConsumedUiState.SessionGroup(session = session(), reels = reels),
                            ),
                    ),
                ),
        )

    private fun session() =
        CaptureSession(
            id = SessionId(SESSION_ID),
            sourceApp = SourceApp.INSTAGRAM_REELS,
            packageName = "com.instagram.android",
            startedAtMs = 1_700_000_000_000,
            endedAtMs = 1_700_000_060_000,
            reelCount = 1,
        )

    private fun span(
        suffix: String,
        app: SourceApp = SourceApp.INSTAGRAM_REELS,
    ) = WatchSpan(
        id = WatchSpanId("0198aaa$suffix-0000-7000-8000-000000000000"),
        sessionId = SessionId(SESSION_ID),
        sourceApp = app,
        enterAt = Instant.ofEpochMilli(1_700_000_010_000),
        exitAt = Instant.ofEpochMilli(1_700_000_011_000),
        dwellMs = 1_000,
        loopCount = 0,
        wasReplayed = false,
        interacted = false,
        interactions = emptySet(),
        exitVelocity = 0f,
        contentHash = "h",
        attention = AttentionSignals(DwellBucket.BRIEF, false, false, 0.5f, 0f, 0.3f),
    )

    private companion object {
        const val SESSION_ID = "01980001-0000-7000-8000-000000000000"
    }
}
