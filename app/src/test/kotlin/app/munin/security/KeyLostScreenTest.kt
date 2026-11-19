package app.munin.security

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.R
import app.munin.core.crypto.KeyLossReason
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The key-recovery screen. Starting over deletes memories that can no longer be read, so the screen must
 * explain why the key was lost and must never start over on a single tap.
 *
 * `application = Application::class` keeps Hilt out: the screen is a pure composable.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class KeyLostScreenTest {
    @get:Rule val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private var startedFresh = 0

    private fun show(reason: KeyLossReason) {
        compose.setContent { KeyLostScreen(reason = reason, onStartFresh = { startedFresh++ }) }
    }

    @Test
    fun `explains each kind of key loss in its own words`() {
        val expected =
            mapOf(
                KeyLossReason.KEY_INVALIDATED to R.string.key_lost_reason_invalidated,
                KeyLossReason.WRAPPED_KEY_UNREADABLE to R.string.key_lost_reason_unreadable,
                KeyLossReason.WRAPPED_KEY_TRUNCATED to R.string.key_lost_reason_truncated,
                KeyLossReason.KEYSTORE_UNUSABLE to R.string.key_lost_reason_keystore,
            )
        assertThat(expected.keys).containsExactlyElementsIn(KeyLossReason.entries)
        val reason = KeyLossReason.WRAPPED_KEY_UNREADABLE
        show(reason)

        compose.onNodeWithText(context.getString(expected.getValue(reason))).assertIsDisplayed()
    }

    @Test
    fun `the first tap only asks for confirmation`() {
        show(KeyLossReason.KEY_INVALIDATED)

        compose.onNodeWithTag(KEY_LOST_START_FRESH).performClick()

        assertThat(startedFresh).isEqualTo(0)
        compose.onNodeWithText(context.getString(R.string.key_lost_confirm_body)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.key_lost_action_confirm)).assertIsDisplayed()
    }

    @Test
    fun `the second tap starts a fresh vault exactly once`() {
        show(KeyLossReason.KEY_INVALIDATED)

        compose.onNodeWithTag(KEY_LOST_START_FRESH).performClick()
        compose.onNodeWithTag(KEY_LOST_START_FRESH).performClick()

        assertThat(startedFresh).isEqualTo(1)
    }
}
