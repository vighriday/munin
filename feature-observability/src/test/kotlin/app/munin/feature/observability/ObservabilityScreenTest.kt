package app.munin.feature.observability

import android.app.Application
import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.observability.model.AuditRecord
import app.munin.observability.model.ComponentStatus
import app.munin.observability.model.ComponentType
import app.munin.observability.model.DeviceSessionIdentity
import app.munin.observability.model.HealthState
import app.munin.observability.model.ObservabilitySnapshot
import app.munin.observability.model.Severity
import app.munin.observability.model.TelemetryKind
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * The God View, rendered.
 *
 * The point of these is the line drawn in `res/values/strings.xml`: prose is localized, machine
 * tokens are not. Both halves are asserted, because either one failing alone is a real defect —
 * an untranslated panel, or a panel whose component names no longer match the audit export.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ObservabilityScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun render(state: ObservabilityUiState) {
        compose.setContent {
            ObservabilityContent(state, onExport = {}, snackbar = remember { SnackbarHostState() })
        }
    }

    /**
     * Scroll the panel until [text] is composed. A LazyColumn does not compose what is off-screen.
     *
     * Matched exactly, not as a substring: ComponentType contains both VAULT and KEY_VAULT, so a
     * substring match is ambiguous and passes or fails on where the list happens to have scrolled.
     */
    private fun scrollTo(text: String) = compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))

    // --- The panel never lies about what is running ---

    @Test
    fun `every subsystem has a row before anything has reported`() {
        render(ObservabilityUiState())

        // The rule: present-but-idle, never omitted. A component with no telemetry still gets a
        // row, so an absent subsystem is visibly absent rather than silently missing.
        ComponentType.entries.forEach { component ->
            scrollTo(component.name)
            compose.onNodeWithText(component.name).assertIsDisplayed()
        }
    }

    @Test
    fun `the waiting card is shown only until the first signal arrives`() {
        val waiting = context.getString(R.string.god_view_waiting_title)
        render(ObservabilityUiState())

        compose.onNodeWithText(waiting).assertIsDisplayed()
    }

    @Test
    fun `the waiting card is gone once a component reports`() {
        val waiting = context.getString(R.string.god_view_waiting_title)
        render(ObservabilityUiState(snapshot = snapshot(components = listOf(status()))))

        compose.onNodeWithText(waiting).assertDoesNotExist()
    }

    @Test
    fun `an empty audit trail says why it is empty`() {
        render(ObservabilityUiState())

        val empty = context.getString(R.string.god_view_audit_empty)
        scrollTo(empty)
        compose.onNodeWithText(empty).assertIsDisplayed()
    }

    // --- Accessibility ---

    @Test
    fun `a health dot announces its state, which colour alone never did`() {
        render(ObservabilityUiState(snapshot = snapshot(components = listOf(status(HealthState.DEGRADED)))))

        val spoken = context.getString(R.string.god_view_health_description, "degraded")
        scrollTo("DEGRADED")

        // Not a count: the top-bar rollup legitimately carries the same description as the row that
        // caused it, and how many rows a LazyColumn has composed is not this test's subject.
        assertThat(compose.onAllNodesWithContentDescription(spoken).fetchSemanticsNodes()).isNotEmpty()
    }

    @Test
    fun `the summary light speaks for a component that is not even on screen`() {
        render(
            ObservabilityUiState(
                snapshot =
                    snapshot(
                        components =
                            listOf(
                                status(HealthState.HEALTHY, ComponentType.CAPTURE_SERVICE),
                                status(HealthState.STOPPED, ComponentType.VAULT),
                            ),
                    ),
            ),
        )

        // VAULT is the eleventh row and is not composed at this scroll position, so the single node
        // announcing STOPPED can only be the light in the top bar. That is the rollup doing its job:
        // the worst state in the system reaches the user without them scrolling to find it.
        val stopped = context.getString(R.string.god_view_health_description, "stopped")
        compose.onAllNodesWithContentDescription(stopped).assertCountEquals(1)
    }

    @Test
    fun `a severity dot announces its level`() {
        render(ObservabilityUiState(recentAudit = listOf(audit(severity = Severity.ERROR))))

        val spoken = context.getString(R.string.god_view_severity_description, "error")
        scrollTo("vault opened")
        compose.onNodeWithContentDescription(spoken).assertExists()
    }

    @Test
    fun `a counter is one node that names itself`() {
        render(ObservabilityUiState(snapshot = snapshot(counters = mapOf("data.total" to 5L))))
        scrollTo(context.getString(R.string.god_view_section_counters))

        // Merged, so a screen reader reads "Data: 5" rather than stopping on the number and the word
        // separately with nothing joining them.
        val spoken =
            context.getString(
                R.string.god_view_counter_description,
                context.getString(R.string.god_view_counter_data),
                5,
            )
        compose.onNodeWithContentDescription(spoken).assertExists()
    }

    // --- Localization: prose yes, machine tokens no ---

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "es")
    fun `the chrome is translated and the machine tokens are not`() {
        render(ObservabilityUiState(snapshot = snapshot(components = listOf(status()))))

        // Prose: comes from values-es, so it must differ from the English default.
        val counters = context.getString(R.string.god_view_section_counters)
        assertThat(counters).isEqualTo("Contadores")
        scrollTo(counters)
        compose.onNodeWithText(counters).assertIsDisplayed()

        // Token: the same string that appears in the audit export and in ComponentType. Translating
        // this would break the one property the panel exists for — that what you read is what you
        // grep afterwards.
        scrollTo("CAPTURE_SERVICE")
        compose.onNodeWithText("CAPTURE_SERVICE").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "es")
    fun `a spoken health state keeps its untranslated token inside translated wording`() {
        render(ObservabilityUiState(snapshot = snapshot(components = listOf(status(HealthState.FAILED)))))

        val spoken = context.getString(R.string.god_view_health_description, "failed")
        assertThat(spoken).startsWith("estado:") // the wording is Spanish
        assertThat(spoken).endsWith("failed") // the state is not
        scrollTo("FAILED")
        compose.onAllNodesWithContentDescription(spoken).assertCountEquals(2) // row + top-bar rollup
    }

    @Test
    fun `the title reads from resources, not from a literal with a leading space`() {
        render(ObservabilityUiState())

        // The old title was the string "  God View" — two spaces used as padding, which do not mirror
        // under a right-to-left layout the way a start-padding modifier does.
        compose.onNodeWithText(context.getString(R.string.god_view_title)).assertIsDisplayed()
    }

    // --- Fixtures ---

    private fun snapshot(
        components: List<ComponentStatus> = emptyList(),
        counters: Map<String, Long> = emptyMap(),
    ) = ObservabilitySnapshot(
        updatedAt = Instant.EPOCH,
        components = components,
        identity = DeviceSessionIdentity.UNKNOWN,
        counters = counters,
        recentAudit = emptyList(),
    )

    private fun status(
        health: HealthState = HealthState.HEALTHY,
        component: ComponentType = ComponentType.CAPTURE_SERVICE,
    ) = ComponentStatus(
        component = component,
        label = component.name.lowercase(),
        health = health,
        lastMessage = null,
        lastSeen = Instant.EPOCH,
        eventCount = 3L,
        metrics = emptyMap(),
    )

    private fun audit(severity: Severity = Severity.INFO) =
        AuditRecord(
            seq = 1L,
            at = Instant.EPOCH,
            kind = TelemetryKind.LIFECYCLE,
            component = ComponentType.VAULT,
            label = "vault",
            state = HealthState.HEALTHY,
            severity = severity,
            message = "vault opened",
            sessionId = null,
            correlationId = null,
            attributes = emptyMap(),
        )
}
