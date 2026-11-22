package app.munin.feature.settings

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.ai.ondevice.NanoStatus
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Gemini Nano's row says what state the model is in and offers the download only where it is allowed. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NanoModelRowTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private var downloads = 0

    private fun card(
        nano: NanoUiState,
        sealed: Boolean = false,
    ) {
        compose.setContent {
            MaterialTheme {
                ModelCard(
                    state = ModelUiState(),
                    outcome = null,
                    nano = nano,
                    sealed = sealed,
                    onDownloadNano = { downloads++ },
                    onInstall = { _, _ -> },
                )
            }
        }
    }

    private val downloadLabel get() = context.getString(R.string.nano_action_download)

    private fun assertStatus(res: Int) {
        compose.onNodeWithTag(NANO_STATUS_TAG).assertTextEquals(context.getString(res))
    }

    @Test
    fun `a phone with nano ready says so and offers nothing to download`() {
        card(NanoUiState(status = NanoStatus.READY))

        assertStatus(R.string.nano_status_ready)
        compose.onNodeWithText(downloadLabel).assertDoesNotExist()
    }

    @Test
    fun `a downloadable model can be downloaded`() {
        card(NanoUiState(status = NanoStatus.DOWNLOADABLE))

        assertStatus(R.string.nano_status_downloadable)
        compose.onNodeWithText(downloadLabel).assertIsDisplayed().performClick()

        assertThat(downloads).isEqualTo(1)
    }

    @Test
    fun `sealed mode explains itself and offers no download`() {
        card(NanoUiState(status = NanoStatus.DOWNLOADABLE), sealed = true)

        assertStatus(R.string.nano_status_downloadable_sealed)
        compose.onNodeWithText(downloadLabel).assertDoesNotExist()
    }

    @Test
    fun `a phone without nano says so`() {
        card(NanoUiState(status = NanoStatus.UNAVAILABLE))

        assertStatus(R.string.nano_status_unavailable)
        compose.onNodeWithText(downloadLabel).assertDoesNotExist()
    }

    @Test
    fun `a download in progress hides the button and a failure is shown`() {
        card(NanoUiState(status = NanoStatus.DOWNLOADABLE, downloading = true, failed = true))

        assertStatus(R.string.nano_status_downloading)
        compose.onNodeWithText(downloadLabel).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.nano_download_failed)).assertIsDisplayed()
    }

    @Test
    fun `quota used up says when it returns`() {
        card(NanoUiState(status = NanoStatus.EXHAUSTED))

        assertStatus(R.string.nano_status_exhausted)
    }
}
