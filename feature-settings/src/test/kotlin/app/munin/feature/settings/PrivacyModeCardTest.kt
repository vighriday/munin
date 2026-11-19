package app.munin.feature.settings

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.ai.firebase.CloudStatus
import app.munin.core.routing.PrivacyMode
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The privacy mode is a radio group: the current mode reads as selected, and each row is one target. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PrivacyModeCardTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private var chosen: PrivacyMode? = null

    private fun card(
        mode: PrivacyMode,
        status: CloudStatus,
    ) {
        compose.setContent {
            MaterialTheme { PrivacyModeCard(mode = mode, cloudStatus = status, onSelect = { chosen = it }) }
        }
    }

    private fun row(titleRes: Int): SemanticsNodeInteraction =
        compose.onNode(hasText(context.getString(titleRes), substring = true) and isSelectable())

    @Test
    fun `the current mode is the selected option`() {
        card(PrivacyMode.BALANCED, CloudStatus.Ready("gemini-3.5-flash-lite"))

        row(R.string.privacy_mode_balanced_title).assertIsSelected()
        row(R.string.privacy_mode_sealed_title).assertIsNotSelected()
        row(R.string.privacy_mode_boost_title).assertIsNotSelected()
    }

    @Test
    fun `tapping another mode reports it`() {
        card(PrivacyMode.BALANCED, CloudStatus.Ready("gemini-3.5-flash-lite"))

        row(R.string.privacy_mode_sealed_title).performClick()

        assertThat(chosen).isEqualTo(PrivacyMode.SEALED)
    }

    @Test
    fun `the status line names the cloud model when the cloud is ready`() {
        card(PrivacyMode.BALANCED, CloudStatus.Ready("gemini-3.5-flash-lite"))

        compose.onNodeWithTag(CLOUD_STATUS_TAG)
            .assertTextEquals(context.getString(R.string.cloud_status_ready, "gemini-3.5-flash-lite"))
    }

    @Test
    fun `the status line says why the cloud is unavailable`() {
        card(PrivacyMode.SEALED, CloudStatus.OffInSealedMode)
        compose.onNodeWithTag(CLOUD_STATUS_TAG).assertTextEquals(context.getString(R.string.cloud_status_sealed))
    }

    @Test
    fun `a build without a project says so`() {
        card(PrivacyMode.BALANCED, CloudStatus.NotConfigured)
        compose.onNodeWithTag(CLOUD_STATUS_TAG)
            .assertTextEquals(context.getString(R.string.cloud_status_not_configured))
    }
}
