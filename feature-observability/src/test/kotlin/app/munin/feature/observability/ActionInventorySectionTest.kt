package app.munin.feature.observability

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.model.SourceApp
import app.munin.observability.action.ActionInventory
import app.munin.observability.action.DiscoveredControl
import app.munin.observability.action.NodeAction
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The read-only action inventory, rendered.
 *
 * The property under test throughout is that the panel does not overstate. Three different empty
 * states must read as three different facts, a control whose handler sits on an ancestor must not be
 * shown as directly tappable, and nothing anywhere may read as an offer to act.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ActionInventorySectionTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    // --- Three empty states, three different facts ---

    @Test
    fun `nothing observed yet says so, rather than showing an empty list`() {
        compose.setContent { ActionInventoryCard(ActionInventory.NONE) }

        compose.onNodeWithText(context.getString(R.string.god_view_actions_never_observed)).assertIsDisplayed()
    }

    @Test
    fun `a refused surface says it was refused, and names it`() {
        compose.setContent { ActionInventoryCard(inventory(denied = "DENIED_CHAT")) }

        // "We did not look" is not "there was nothing there". Rendering both as a blank list would
        // hide the single most important thing this panel can tell you: that the gate held.
        compose.onNodeWithText(context.getString(R.string.god_view_actions_denied, "DENIED_CHAT")).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.god_view_actions_none_found)).assertDoesNotExist()
    }

    @Test
    fun `a reel that offered nothing says that, not that we refused to look`() {
        compose.setContent { ActionInventoryCard(inventory(scanned = 40)) }

        compose.onNodeWithText(context.getString(R.string.god_view_actions_none_found)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.god_view_actions_never_observed)).assertDoesNotExist()
    }

    // --- Not overstating what was found ---

    @Test
    fun `a short list is accompanied by how much was scanned`() {
        compose.setContent { ActionInventoryCard(inventory(controls = listOf(control()), scanned = 212)) }

        // Without this, one row reads as "Instagram exposes one control" rather than "one of 212
        // nodes was a control we could name".
        val scanned = context.resources.getQuantityString(R.plurals.god_view_actions_scanned, 212, 212)
        compose.onNodeWithText(scanned).assertIsDisplayed()
    }

    @Test
    fun `nodes that were skipped are counted on screen, never dropped silently`() {
        compose.setContent { ActionInventoryCard(inventory(controls = listOf(control()), unaddressable = 7)) }

        val skipped = context.resources.getQuantityString(R.plurals.god_view_actions_unaddressable, 7, 7)
        compose.onNodeWithText(skipped).assertIsDisplayed()
    }

    @Test
    fun `a control reached through its parent is not shown as directly tappable`() {
        compose.setContent {
            ActionInventoryCard(
                inventory(
                    controls =
                        listOf(
                            control(
                                label = "Like",
                                actions = setOf(NodeAction.LONG_CLICK),
                                ancestorDepth = 2,
                            ),
                        ),
                ),
            )
        }

        val viaParent = context.resources.getQuantityString(R.plurals.god_view_actions_via_parent, 2, 2)
        compose.onNodeWithText(viaParent).assertIsDisplayed()
    }

    @Test
    fun `a control nothing would receive a tap on says exactly that`() {
        compose.setContent {
            ActionInventoryCard(
                inventory(controls = listOf(control(label = "Views", actions = setOf(NodeAction.LONG_CLICK)))),
            )
        }

        compose.onNodeWithText(context.getString(R.string.god_view_actions_not_addressable)).assertIsDisplayed()
    }

    @Test
    fun `a redacted label is flagged, so a fingerprint is never read as a name`() {
        compose.setContent {
            ActionInventoryCard(
                inventory(controls = listOf(control(label = "83 chars · a1b2c3d4", redacted = true))),
            )
        }

        compose.onNodeWithText(context.getString(R.string.god_view_actions_label_redacted)).assertIsDisplayed()
    }

    // --- The panel says what it is ---

    @Test
    fun `the read-only disclaimer is always present, in every state`() {
        compose.setContent { ActionInventoryCard(ActionInventory.NONE) }

        compose.onNodeWithText(context.getString(R.string.god_view_actions_disclaimer)).assertIsDisplayed()
    }

    @Test
    fun `a control is one node for a screen reader, not three`() {
        compose.setContent {
            ActionInventoryCard(
                inventory(
                    controls =
                        listOf(control(label = "Like", actions = setOf(NodeAction.CLICK, NodeAction.LONG_CLICK))),
                ),
            )
        }

        // Reading the id, the label and the action list as separate stops leaves the listener to
        // assemble the row themselves — the same failure the Mirror's stat rows had.
        compose.onNodeWithContentDescription("Like · CLICK, LONG_CLICK").assertExists()
    }

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "es")
    fun `the prose is translated and the action names are not`() {
        compose.setContent {
            ActionInventoryCard(
                inventory(controls = listOf(control(label = "Me gusta", actions = setOf(NodeAction.CLICK)))),
            )
        }

        assertThat(context.getString(R.string.god_view_section_actions)).isEqualTo("Acciones que ofrece este reel")
        // CLICK is the framework's vocabulary. A translated one would not match the docs or the logs.
        compose.onNodeWithText("CLICK").assertIsDisplayed()
    }

    // --- Fixtures ---

    private fun inventory(
        controls: List<DiscoveredControl> = emptyList(),
        scanned: Int = 10,
        unaddressable: Int = 0,
        denied: String? = null,
    ) = ActionInventory(
        sourceApp = SourceApp.INSTAGRAM_REELS,
        surface = denied ?: "REEL_PLAYER",
        controls = controls,
        nodesScanned = scanned,
        unaddressable = unaddressable,
        capturedAtMs = 1_700_000_000_000,
        deniedReason = denied,
    )

    private fun control(
        label: String? = "Like",
        actions: Set<NodeAction> = setOf(NodeAction.CLICK),
        ancestorDepth: Int? = null,
        redacted: Boolean = false,
    ) = DiscoveredControl(
        viewId = "com.instagram.android:id/like_button",
        className = "android.widget.ImageView",
        label = label,
        labelRedacted = redacted,
        actions = actions,
        clickableAncestorDepth = ancestorDepth,
        visibleToUser = true,
        enabled = true,
    )
}
