package app.munin.recorder.action

import app.munin.core.model.SourceApp
import app.munin.observability.action.ActionInventory
import app.munin.observability.action.NodeAction
import app.munin.recorder.Surface
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The action-discovery probe.
 *
 * This is the read-only half of the automation question: it reports what the app on screen advertises
 * it can do, and performs nothing. Two properties are load-bearing and pinned hardest — that the
 * surface gate refuses anything but a reel player, and that a long string can never travel through a
 * control label.
 */
class ActionInventoryProbeTest {
    private fun probe(
        nodes: List<ProbedNode>,
        surface: Surface = Surface.REEL_PLAYER,
    ) = ActionInventoryProbe.inventory(SourceApp.INSTAGRAM_REELS, surface, nodes, atMs = 1_000)

    private fun node(
        id: String? = null,
        label: String? = null,
        depth: Int = 0,
        actions: Set<NodeAction> = emptySet(),
        className: String? = "android.widget.ImageView",
        parent: Int? = null,
    ) = ProbedNode(
        viewId = id,
        className = className,
        label = label,
        depth = depth,
        actions = actions,
        parentIndex = parent,
    )

    // --- The surface gate runs first and wins ---

    @Test
    fun `a denied surface yields nothing, and says it was denied`() {
        val nodes = listOf(node(id = "like_button", label = "Like", actions = setOf(NodeAction.CLICK)))

        val inventory = probe(nodes, surface = Surface.DENIED_CHAT)

        // Instagram renders the same clips_* player widgets inside a DM thread, which is how the
        // 2026-07-07 leak happened. A positive signal is never enough on its own.
        assertThat(inventory.controls).isEmpty()
        assertThat(inventory.deniedReason).isEqualTo("DENIED_CHAT")
    }

    @Test
    fun `an unknown surface is refused too, not treated as probably fine`() {
        val nodes = listOf(node(id = "x", actions = setOf(NodeAction.CLICK)))

        assertThat(probe(nodes, surface = Surface.UNKNOWN).deniedReason).isEqualTo("UNKNOWN")
    }

    @Test
    fun `a refusal is distinguishable from an empty reel`() {
        // "We did not look" and "there was nothing there" are different facts. A panel that showed the
        // same blank state for both would be lying about one of them.
        val denied = probe(listOf(node(id = "a", actions = setOf(NodeAction.CLICK))), Surface.DENIED_STORY)
        val empty = probe(emptyList())

        assertThat(denied.deniedReason).isNotNull()
        assertThat(empty.deniedReason).isNull()
        assertThat(denied.nodesScanned).isEqualTo(1) // it saw a node and refused it anyway
        assertThat(empty.nodesScanned).isEqualTo(0)
    }

    // --- A label is only ever a label ---

    @Test
    fun `a short control label passes through as written`() {
        val inventory = probe(listOf(node(id = "like_button", label = "Like", actions = setOf(NodeAction.CLICK))))

        val control = inventory.controls.single()
        assertThat(control.label).isEqualTo("Like")
        assertThat(control.labelRedacted).isFalse()
    }

    @Test
    fun `an over-long label cannot travel through this type`() {
        val body = "Hey are we still on for tomorrow? I finished the thing you asked about last week"
        assertThat(body.length).isGreaterThan(ActionInventoryProbe.MAX_LABEL_CHARS)

        val control =
            probe(listOf(node(id = "row", label = body, actions = setOf(NodeAction.CLICK)))).controls.single()

        // Defense in depth behind the surface gate: even if a walk somehow reached a surface it should
        // never have reached, the value is replaced by a length and a one-way fingerprint.
        assertThat(control.labelRedacted).isTrue()
        assertThat(control.label).doesNotContain("tomorrow")
        assertThat(control.label).contains("${body.length} chars")
    }

    @Test
    fun `the view id survives redaction, because it is structural not personal`() {
        val control =
            probe(
                listOf(
                    node(
                        id = "com.instagram.android:id/row_thread",
                        label = "x".repeat(200),
                        actions = setOf(NodeAction.CLICK),
                    ),
                ),
            ).controls.single()

        assertThat(control.viewId).isEqualTo("com.instagram.android:id/row_thread")
        assertThat(control.labelRedacted).isTrue()
    }

    // --- What is addressable, and what only looks addressable ---

    @Test
    fun `a node with no advertised action is not a control`() {
        val inventory = probe(listOf(node(id = "caption", label = "some caption text")))

        assertThat(inventory.controls).isEmpty()
        assertThat(inventory.unaddressable).isEqualTo(0) // it had no action at all, so it is not a miss
    }

    @Test
    fun `an actionable node with neither id nor label is counted, not listed`() {
        val inventory =
            probe(
                listOf(
                    node(id = "like_button", label = "Like", actions = setOf(NodeAction.CLICK)),
                    node(actions = setOf(NodeAction.CLICK)),
                    node(actions = setOf(NodeAction.CLICK)),
                ),
            )

        // Silently dropping these would turn "Instagram exposes 3 actionable nodes, 1 of which you can
        // aim at" into "Instagram exposes 1 thing" — a different and wrong claim.
        assertThat(inventory.controls).hasSize(1)
        assertThat(inventory.unaddressable).isEqualTo(2)
    }

    @Test
    fun `a clickable node reports no ancestor, because it needs none`() {
        val control =
            probe(listOf(node(id = "like_button", label = "Like", actions = setOf(NodeAction.CLICK)))).controls.single()

        assertThat(control.clickableAncestorDepth).isNull()
        assertThat(control.addressable).isTrue()
    }

    @Test
    fun `an image inside a clickable container reports how far up the handler is`() {
        // The single most common reason a naive automation taps nothing: the thing carrying the label
        // is not the thing carrying the click handler.
        val inventory =
            probe(
                listOf(
                    node(
                        id = "action_bar",
                        depth = 0,
                        actions = setOf(NodeAction.CLICK),
                        className = "android.view.ViewGroup",
                    ),
                    node(
                        id = "like_icon",
                        label = "Like",
                        depth = 1,
                        actions = setOf(NodeAction.LONG_CLICK),
                        parent = 0,
                    ),
                ),
            )

        val icon = inventory.controls.single { it.viewId == "like_icon" }
        assertThat(icon.clickableAncestorDepth).isEqualTo(1)
        assertThat(icon.addressable).isTrue()
    }

    @Test
    fun `the distance counts tree levels the walk never recorded`() {
        // The walk records only interactive nodes, so the chain has holes. Reporting the number of
        // recorded hops instead of real tree depth would understate how far up the handler sits.
        val inventory =
            probe(
                listOf(
                    node(id = "root", depth = 0, actions = setOf(NodeAction.CLICK)),
                    // depths 1 and 2 were plain layout containers and were not recorded
                    node(id = "icon", label = "Like", depth = 3, actions = setOf(NodeAction.LONG_CLICK), parent = 0),
                ),
            )

        assertThat(inventory.controls.single { it.viewId == "icon" }.clickableAncestorDepth).isEqualTo(3)
    }

    @Test
    fun `an uncle is never mistaken for a parent`() {
        // The bug this design exists to prevent. Inferring ancestry by scanning back for the nearest
        // shallower entry would find `other_bar` — a sibling subtree at the right depth — and report
        // that "Like" sits inside a clickable container it has nothing to do with. Following the
        // recorded parent link finds the truth: nothing above it is clickable.
        val inventory =
            probe(
                listOf(
                    node(id = "other_bar", depth = 1, actions = setOf(NodeAction.CLICK)),
                    node(id = "my_bar", depth = 1, actions = setOf(NodeAction.SCROLL_FORWARD)),
                    node(
                        id = "like_icon",
                        label = "Like",
                        depth = 2,
                        actions = setOf(NodeAction.LONG_CLICK),
                        parent = 1,
                    ),
                ),
            )

        val icon = inventory.controls.single { it.viewId == "like_icon" }
        assertThat(icon.clickableAncestorDepth).isNull()
        assertThat(icon.addressable).isFalse()
    }

    @Test
    fun `the chain is followed past a non-clickable ancestor`() {
        val inventory =
            probe(
                listOf(
                    node(id = "root", depth = 0, actions = setOf(NodeAction.CLICK)),
                    node(id = "mid", depth = 1, actions = setOf(NodeAction.SCROLL_FORWARD), parent = 0),
                    node(id = "icon", label = "Like", depth = 2, actions = setOf(NodeAction.LONG_CLICK), parent = 1),
                ),
            )

        assertThat(inventory.controls.single { it.viewId == "icon" }.clickableAncestorDepth).isEqualTo(2)
    }

    @Test
    fun `a node with no clickable ancestor is reported as not addressable`() {
        val inventory =
            probe(
                listOf(
                    node(id = "root", depth = 0, actions = setOf(NodeAction.SCROLL_FORWARD)),
                    node(id = "label", label = "Views", depth = 1, actions = setOf(NodeAction.LONG_CLICK), parent = 0),
                ),
            )

        val control = inventory.controls.single { it.viewId == "label" }
        assertThat(control.clickableAncestorDepth).isNull()
        assertThat(control.addressable).isFalse()
    }

    @Test
    fun `a root node with no parent link does not crash the walk`() {
        val control =
            probe(
                listOf(node(id = "orphan", label = "Views", actions = setOf(NodeAction.LONG_CLICK))),
            ).controls.single()

        assertThat(control.clickableAncestorDepth).isNull()
    }

    @Test
    fun `the scan count reflects the whole walk, not just what was listed`() {
        val inventory =
            probe(
                listOf(
                    node(id = "a", label = "Like", actions = setOf(NodeAction.CLICK)),
                    node(id = "b", label = "caption"),
                    node(id = "c", label = "more caption"),
                ),
            )

        // A short controls list must read as "few controls", never as "the walk failed".
        assertThat(inventory.controls).hasSize(1)
        assertThat(inventory.nodesScanned).isEqualTo(3)
    }

    @Test
    fun `nothing observed yet is not the same as nothing found`() {
        assertThat(ActionInventory.NONE.deniedReason).isNull()
        assertThat(ActionInventory.NONE.neverObserved).isTrue()
        assertThat(ActionInventory.NONE.isEmpty).isTrue()
    }
}
