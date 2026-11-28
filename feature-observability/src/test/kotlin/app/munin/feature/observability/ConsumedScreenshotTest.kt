package app.munin.feature.observability

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.AttentionSignals
import app.munin.core.model.DwellBucket
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.core.ui.theme.MuninTheme
import app.munin.vault.CaptureSession
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/** Renders Consumed in both themes for review. Opt-in: `-Pmunin.screenshots`. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-hdpi")
class ConsumedScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun session(id: String) =
        CaptureSession(
            id = SessionId(id),
            sourceApp = SourceApp.INSTAGRAM_REELS,
            packageName = "com.instagram.android",
            startedAtMs = 1_700_000_000_000,
            endedAtMs = 1_700_000_600_000,
            reelCount = 3,
        )

    private fun span(
        n: Int,
        creator: String,
        caption: String,
    ) = WatchSpan(
        id = WatchSpanId("0198aaa$n-0000-7000-8000-000000000000"),
        sessionId = SessionId(SESSION),
        sourceApp = SourceApp.INSTAGRAM_REELS,
        enterAt = Instant.ofEpochMilli(1_700_000_010_000 + n * 60_000L),
        exitAt = Instant.ofEpochMilli(1_700_000_040_000 + n * 60_000L),
        dwellMs = 30_000,
        loopCount = 1,
        wasReplayed = false,
        interacted = false,
        interactions = emptySet(),
        exitVelocity = 0f,
        contentHash = "h$n",
        attention = AttentionSignals(DwellBucket.DEEP, false, false, 0.8f, 0f, 0.3f),
        creatorHandle = creator,
        captionText = caption,
    )

    @Test
    fun consumed() {
        var dark by mutableStateOf(false)
        val reels =
            listOf(
                span(1, "@pastaqueen", "Garlic butter pasta in ten minutes"),
                span(2, "@runcoach", "Fix your cadence with one cue"),
                span(3, "@lisbonlocal", "Three cafés locals actually go to"),
            )
        val state =
            ConsumedUiState(
                groups =
                    listOf(
                        ConsumedUiState.AppGroup(
                            appName = "Instagram Reels",
                            sessions =
                                listOf(
                                    ConsumedUiState.SessionGroup(session = session(SESSION), reels = reels),
                                    ConsumedUiState.SessionGroup(session = session(OLDER), reels = reels.take(2)),
                                ),
                        ),
                    ),
            )
        compose.setContent { MuninTheme(darkTheme = dark) { ConsumedContent(state) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/consumed_light.png")
        dark = true
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/consumed_dark.png")
    }

    private companion object {
        const val SESSION = "01980001-0000-7000-8000-000000000000"
        const val OLDER = "01980002-0000-7000-8000-000000000000"
    }
}
