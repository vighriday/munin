package app.munin.feature.settings

import android.content.Context
import android.text.format.Formatter
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.ai.ondevice.GemmaDownloadStart
import app.munin.core.ai.ondevice.GemmaState
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Gemma's row offers exactly the action its state allows, and Sealed mode allows no download. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GemmaModelRowTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val size = 2_588_147_712L
    private var downloads = 0
    private var cancels = 0
    private var mobileData: Boolean? = null

    private fun card(
        gemma: GemmaUiState,
        sealed: Boolean = false,
    ) {
        compose.setContent {
            MaterialTheme {
                ModelCard(
                    state = ModelUiState(),
                    outcome = null,
                    nano = NanoUiState(),
                    sealed = sealed,
                    onDownloadNano = {},
                    gemma = gemma,
                    onDownloadGemma = { downloads++ },
                    onCancelGemma = { cancels++ },
                    onGemmaMobileData = { mobileData = it },
                    onInstall = { _, _ -> },
                )
            }
        }
    }

    private val download get() = context.getString(R.string.gemma_action_download)
    private val cancel get() = context.getString(R.string.gemma_action_cancel)
    private val mobile get() = context.getString(R.string.gemma_mobile_data)

    private fun sizeText(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    @Test
    fun `a phone without the model can download it`() {
        card(GemmaUiState(model = GemmaState.NotInstalled(size)))

        compose
            .onNodeWithTag(GEMMA_STATUS_TAG)
            .assertTextEquals(context.getString(R.string.gemma_status_absent, sizeText(size)))
        compose.onNodeWithText(download).performClick()

        assertThat(downloads).isEqualTo(1)
    }

    @Test
    fun `sealed mode explains itself and offers no download or data switch`() {
        card(GemmaUiState(model = GemmaState.NotInstalled(size)), sealed = true)

        compose
            .onNodeWithTag(GEMMA_STATUS_TAG)
            .assertTextEquals(context.getString(R.string.gemma_status_absent_sealed, sizeText(size)))
        compose.onNodeWithText(download).assertDoesNotExist()
        compose.onNodeWithContentDescription(mobile).assertDoesNotExist()
    }

    @Test
    fun `a running download shows its bytes and can be cancelled`() {
        card(GemmaUiState(model = GemmaState.Downloading(1_000_000_000, size, waitingForNetwork = false)))

        compose
            .onNodeWithTag(GEMMA_STATUS_TAG)
            .assertTextEquals(
                context.getString(R.string.gemma_status_downloading, sizeText(1_000_000_000), sizeText(size)),
            )
        compose.onNodeWithText(download).assertDoesNotExist()
        compose.onNodeWithText(cancel).performClick()

        assertThat(cancels).isEqualTo(1)
    }

    @Test
    fun `a queued download says what it is waiting for`() {
        card(GemmaUiState(model = GemmaState.Downloading(0, size, waitingForNetwork = true)))

        compose
            .onNodeWithTag(GEMMA_STATUS_TAG)
            .assertTextEquals(context.getString(R.string.gemma_status_waiting_wifi))
    }

    @Test
    fun `with mobile data allowed it waits for any connection`() {
        card(
            GemmaUiState(
                model = GemmaState.Downloading(0, size, waitingForNetwork = true),
                useMobileData = true,
            ),
        )

        compose
            .onNodeWithTag(GEMMA_STATUS_TAG)
            .assertTextEquals(context.getString(R.string.gemma_status_waiting_network))
    }

    @Test
    fun `all bytes in means the file is being checked`() {
        card(GemmaUiState(model = GemmaState.Downloading(size, size, waitingForNetwork = false)))

        compose
            .onNodeWithTag(GEMMA_STATUS_TAG)
            .assertTextEquals(context.getString(R.string.gemma_status_verifying))
    }

    @Test
    fun `an installed model offers nothing more`() {
        card(GemmaUiState(model = GemmaState.Ready))

        compose.onNodeWithTag(GEMMA_STATUS_TAG).assertTextEquals(context.getString(R.string.gemma_status_ready))
        compose.onNodeWithText(download).assertDoesNotExist()
        compose.onNodeWithText(cancel).assertDoesNotExist()
        compose.onNodeWithContentDescription(mobile).assertDoesNotExist()
    }

    @Test
    fun `a failed download says it will resume`() {
        card(GemmaUiState(model = GemmaState.NotInstalled(size, lastAttemptFailed = true)))

        compose.onNodeWithText(context.getString(R.string.gemma_failed)).assertIsDisplayed()
    }

    @Test
    fun `no room for the model says how much it needs`() {
        card(
            GemmaUiState(
                model = GemmaState.NotInstalled(size),
                notice = GemmaDownloadStart.NOT_ENOUGH_SPACE,
            ),
        )

        compose.onNodeWithText(context.getString(R.string.gemma_no_space, sizeText(size))).assertIsDisplayed()
    }

    @Test
    fun `the mobile data switch reports the choice`() {
        card(GemmaUiState(model = GemmaState.NotInstalled(size)))

        compose.onNodeWithContentDescription(mobile).performClick()

        assertThat(mobileData).isTrue()
    }

    @Test
    fun `a phone that runs no model shows no gemma row`() {
        card(GemmaUiState(model = GemmaState.NotForThisPhone))

        compose.onNodeWithTag(GEMMA_STATUS_TAG).assertDoesNotExist()
    }

    @Test
    fun `a download the ledger could not list says why it did not start`() {
        card(GemmaUiState(model = GemmaState.NotInstalled(size), notice = GemmaDownloadStart.NOT_RECORDED))

        compose.onNodeWithText(context.getString(R.string.gemma_not_recorded)).assertIsDisplayed()
    }
}
