package app.munin.feature.home

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The one-time notice that a fresh vault replaced one whose key could no longer be read. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class HomeFreshVaultBannerTest {
    @get:Rule val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private var restores = 0
    private var acknowledgements = 0

    private fun show(freshVault: Boolean) {
        compose.setContent {
            HomeContent(
                state = HomeUiState(loading = false, freshVault = freshVault),
                header = {},
                onRestoreBackup = { restores++ },
                onAcknowledgeFreshVault = { acknowledgements++ },
            )
        }
    }

    @Test
    fun `shows the notice and its actions after a fresh vault`() {
        show(freshVault = true)

        compose.onNodeWithTag(HOME_FRESH_VAULT_BANNER).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.home_fresh_vault_restore)).performClick()
        compose.onNodeWithText(context.getString(R.string.home_fresh_vault_ack)).performClick()

        assertThat(restores).isEqualTo(1)
        assertThat(acknowledgements).isEqualTo(1)
    }

    @Test
    fun `stays hidden otherwise`() {
        show(freshVault = false)

        compose.onNodeWithTag(HOME_FRESH_VAULT_BANNER).assertDoesNotExist()
    }
}
