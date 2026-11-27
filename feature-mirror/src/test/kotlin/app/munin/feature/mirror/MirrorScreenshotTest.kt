package app.munin.feature.mirror

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.DwellBucket
import app.munin.core.model.SourceApp
import app.munin.core.ui.theme.MuninTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders Mirror in both themes for review. Opt-in: `-Pmunin.screenshots`. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-hdpi")
class MirrorScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun mirror() {
        var dark by mutableStateOf(false)
        val report =
            MirrorReport(
                spanCount = 142,
                totalDwellMs = 2L * 60 * 60 * 1000 + 15 * 60 * 1000,
                replayRate = 0.25f,
                adRate = 0.1f,
                avgAttention = 0.5f,
                topCreators = emptyList(),
                hourHistogram = List(24) { 0 },
                dwellDistribution = mapOf(DwellBucket.DEEP to 7, DwellBucket.BRIEF to 40),
                lateNightShare = 0.4f,
                rabbitHoles = emptyList(),
                perAppSplit = mapOf(SourceApp.INSTAGRAM_REELS to 5_400_000L, SourceApp.YOUTUBE_SHORTS to 2_700_000L),
            )
        compose.setContent { MuninTheme(darkTheme = dark) { MirrorContent(MirrorUiState.Ready(report)) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/mirror_light.png")
        dark = true
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/mirror_dark.png")
    }
}
