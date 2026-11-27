package app.munin.feature.settings.flights

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.routing.AiEngine
import app.munin.core.routing.AiTask
import app.munin.core.routing.DataOrigin
import app.munin.core.routing.LedgerEventKind
import app.munin.core.routing.LedgerOutcome
import app.munin.core.routing.ReasonCode
import app.munin.core.routing.SentPayload
import app.munin.feature.settings.R
import app.munin.vault.FlightRecord
import app.munin.vault.FlightTotals
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

/** Flights shows the measured totals, and tapping a request shows exactly what was recorded for it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FlightsContentTest {
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prompt = "Summarize this reel.\n\nCaption: three ways to fold dumplings"
    private val sent = SentPayload(prompt)

    private val flight =
        FlightRecord(
            seq = 7,
            occurredAtMs = 1_700_000_000_000,
            kind = LedgerEventKind.AI_CALL,
            outcome = LedgerOutcome.SERVED,
            task = AiTask.REEL_SUMMARY,
            engine = AiEngine.CLOUD,
            modelId = "gemini-2.5-flash-lite",
            inferenceMode = "PREFER_IN_CLOUD",
            reasons = listOf(ReasonCode.CLOUD_NO_ON_DEVICE_MODEL),
            origin = DataOrigin.CREATOR_TEXT,
            leftDevice = true,
            destination = "firebasevertexai.googleapis.com",
            payload = sent.text,
            payloadBytes = sent.byteCount,
            payloadSha256 = sent.sha256,
        )

    private fun show(state: FlightsUiState) {
        compose.setContent { MaterialTheme { FlightsContent(state) } }
    }

    @Test
    fun `the totals read as the web words them`() {
        show(FlightsUiState(loading = false, totals = FlightTotals(captionsThisWeek = 3, totalRequests = 3)))

        compose.onNodeWithText(context.getString(R.string.flights_total_history, "0 B")).assertIsDisplayed()
        compose.onNodeWithText("0 images sent").assertIsDisplayed()
        compose.onNodeWithText("3 captions sent this week").assertIsDisplayed()
    }

    @Test
    fun `tapping a request shows its recorded prompt, size and digest`() {
        show(FlightsUiState(loading = false, flights = listOf(flight), totals = FlightTotals(totalRequests = 1)))

        compose.onNodeWithTag(FLIGHTS_LIST_TAG).performScrollToNode(hasText(context.getString(R.string.flights_open)))
        compose.onNodeWithTag(flightTag(flight.seq)).performClick()

        compose.onNodeWithText(context.getString(R.string.flights_payload_label)).assertExists()
        compose.onNodeWithText(prompt).assertExists()
        compose.onNodeWithText(context.getString(R.string.flights_payload_sha, sent.sha256)).assertExists()
        compose.onNodeWithText("${sent.byteCount} bytes (UTF-8)").assertExists()
    }

    @Test
    fun `an unreadable ledger says so instead of showing zero totals`() {
        show(FlightsUiState(loading = false, failed = true))

        compose.onNodeWithText(context.getString(R.string.flights_failed)).assertIsDisplayed()
        compose.onNodeWithTag(FLIGHTS_TOTALS_TAG).assertDoesNotExist()
    }

    @Test
    fun `byte counts use the web's steps`() {
        assertThat(formatBytes(0, Locale.US)).isEqualTo("0 B")
        assertThat(formatBytes(999, Locale.US)).isEqualTo("999 B")
        assertThat(formatBytes(1_500, Locale.US)).isEqualTo("1.5 KB")
        assertThat(formatBytes(2_000_000, Locale.US)).isEqualTo("2.0 MB")
    }
}
