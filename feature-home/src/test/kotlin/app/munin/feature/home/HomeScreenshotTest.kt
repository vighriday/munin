package app.munin.feature.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.ui.theme.MuninTheme
import app.munin.vault.CatchUpProgress
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders Home in both themes for review. Opt-in: `-Pmunin.screenshots`. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-hdpi")
class HomeScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun shoot(
        name: String,
        content: @Composable () -> Unit,
    ) {
        var dark by mutableStateOf(false)
        compose.setContent { MuninTheme(darkTheme = dark) { content() } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${name}_light.png")
        dark = true
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${name}_dark.png")
    }

    @Test
    fun home() =
        shoot("home") {
            HomeContent(
                state =
                    HomeUiState(
                        memoryCount = 128,
                        loading = false,
                        todayCount = 14,
                        topTopics = listOf("pasta", "running form", "Lisbon"),
                        mirrorInsight = "You stayed longest on cooking reels this week.",
                        catchUp = CatchUpProgress(running = true, remaining = 3, onThisPhone = true),
                        recent =
                            listOf(
                                MemorySummary("1", "Garlic butter pasta in ten minutes", "Instagram Reels"),
                                MemorySummary("2", "How to fix your running cadence", "YouTube Shorts"),
                                MemorySummary("3", "Three cafés in Lisbon locals actually go to", "Instagram Reels"),
                                MemorySummary("4", "दस मिनट में लहसुन मक्खन पास्ता", "YouTube Shorts"),
                            ),
                    ),
                header = {},
            )
        }
}
