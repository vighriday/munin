package app.munin

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.ui.theme.MuninTheme
import app.munin.onboarding.OnboardingContent
import app.munin.setup.SetupConsoleContent
import app.munin.setup.SetupSignals
import app.munin.setup.setupPlan
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders first run and the setup console in both themes for review. Opt-in: `-Pmunin.screenshots`.
 *
 * Runs on a plain [Application]: the screens are stateless composables, and Munin's own application
 * builds the Hilt graph, whose key vault needs the AndroidKeyStore that Robolectric doesn't provide.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-hdpi", application = Application::class)
class SetupScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun shoot(
        name: String,
        content: @Composable () -> Unit,
    ) {
        var dark by mutableStateOf(false)
        compose.setContent {
            MuninTheme(darkTheme = dark) {
                Surface(color = MuninTheme.colors.canvas, modifier = Modifier.fillMaxSize()) { content() }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${name}_light.png")
        dark = true
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${name}_dark.png")
    }

    @Test
    fun onboarding() = shoot("onboarding") { OnboardingContent(granted = false, onFinished = {}) }

    @Test
    fun setupConsole() =
        shoot("setup") {
            Box(Modifier.padding(20.dp)) {
                SetupConsoleContent(
                    plan =
                        setupPlan(
                            SetupSignals(
                                accessibilityGranted = true,
                                capturing = true,
                                modelsKnown = true,
                                modelsRequired = 2,
                                modelsReady = 1,
                                visualCaptureOn = false,
                            ),
                        ),
                    activity = emptyList(),
                    outcomeMessage = null,
                    onAction = {},
                    onStopCapture = {},
                    onStopVisual = {},
                    onDismissOutcome = {},
                )
            }
        }
}
