package app.munin.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.ui.theme.MuninTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders Settings in both themes for review, tall enough to show the privacy modes and the
 * sections below them. Opt-in: `-Pmunin.screenshots`.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h1700dp-hdpi")
class SettingsScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun settings() {
        var dark by mutableStateOf(false)
        compose.setContent {
            MuninTheme(darkTheme = dark) {
                Box(Modifier.height(1700.dp)) {
                    SettingsContent(
                        state = SettingsUiState(),
                        backup = BackupUiState(),
                        model = ModelUiState(runsNoModels = true),
                        modelOutcome = null,
                        appLockSupported = true,
                        onAppLockChange = {},
                        onPersonalContextChange = {},
                        onAppCaptureChange = { _, _ -> },
                        onExport = { _, _ -> },
                        onRestore = { _, _ -> },
                        onDismissBackupMessage = {},
                        onBackupError = {},
                        onRetentionChange = {},
                        erase = EraseUiState(),
                        onRequestErase = {},
                        onCancelErase = {},
                        onConfirmErase = {},
                        onInstallModel = { _, _ -> },
                        onPrivacyModeChange = {},
                    )
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings_light.png")
        dark = true
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings_dark.png")
    }
}
