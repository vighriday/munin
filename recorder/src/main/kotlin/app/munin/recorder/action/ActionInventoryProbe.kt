package app.munin.recorder.action

import app.munin.core.model.SourceApp
import app.munin.observability.action.ActionInventory
import app.munin.observability.action.DiscoveredControl
import app.munin.observability.action.NodeAction
import app.munin.recorder.Surface
import app.munin.recorder.diagnostic.Redaction

/**
 * One node as the walk saw it, before any policy is applied.
 *
 * Ancestry is carried explicitly by [parentIndex] rather than inferred from [depth], because the walk
 * records only interactive nodes and so the list has holes. Inferring a parent by scanning back for
 * the nearest shallower entry silently promotes an **uncle** to a parent whenever the real parent was
 * not interactive enough to record — which would make the panel report that "Like" sits inside a
 * clickable container it has nothing to do with. [depth] is still the true tree depth, so the distance
 * to an ancestor stays correct across the levels the walk skipped.
 */
data class ProbedNode(
    val viewId: String?,
    val className: String?,
    val label: String?,
    val depth: Int,
    val actions: Set<NodeAction>,
    /** Index in the same list of the nearest RECORDED ancestor, or null at the root of the walk. */
    val parentIndex: Int? = null,
    val visibleToUser: Boolean = true,
    val enabled: Boolean = true,
)

/**
 * Turns a walked node tree into an [ActionInventory]. Pure: no Android types, no I/O, no clock.
 *
 * Two rules do the real work.
 *
 * **The surface gate runs first and wins.** Instagram renders the same `clips_*` player widgets inside
 * a DM thread — that is exactly how the 2026-07-07 leak happened — so this refuses everything that is
 * not a recognized reel player rather than trusting a positive signal. The refusal is recorded in
 * `deniedReason` instead of silently producing an empty list, because "we did not look" and "there was
 * nothing there" are different facts and a panel that renders them identically is lying about one.
 *
 * **A label is only ever a label.** A control's description is short by nature — "Like", "Comment",
 * "Share". Anything longer is not chrome, it is content, and on a surface this walk should never have
 * reached it could be someone's message. Rather than trust the gate alone, long values are replaced by
 * a length and an 8-hex fingerprint, so a message body physically cannot fit through the type. The
 * view id, which is structural rather than personal, is always kept.
 */
object ActionInventoryProbe {
    /**
     * The longest string still plausibly a control label. Instagram's are one word; YouTube's most
     * verbose ("Like this video along with 1,234 other people") is unusual and still well under.
     */
    const val MAX_LABEL_CHARS = 48

    fun inventory(
        sourceApp: SourceApp,
        surface: Surface,
        nodes: List<ProbedNode>,
        atMs: Long,
    ): ActionInventory {
        if (surface != Surface.REEL_PLAYER) {
            return ActionInventory(
                sourceApp = sourceApp,
                surface = surface.name,
                controls = emptyList(),
                nodesScanned = nodes.size,
                unaddressable = 0,
                capturedAtMs = atMs,
                deniedReason = surface.name,
            )
        }

        val controls = mutableListOf<DiscoveredControl>()
        var unaddressable = 0
        nodes.forEachIndexed { index, node ->
            if (node.actions.isEmpty()) return@forEachIndexed
            // A node with neither an id nor a label cannot be aimed at, and cannot be recognized by a
            // person reading the panel either. Counted, not listed.
            if (node.viewId == null && node.label.isNullOrBlank()) {
                unaddressable++
                return@forEachIndexed
            }
            controls += control(node, nearestClickableAncestor(nodes, index))
        }
        return ActionInventory(
            sourceApp = sourceApp,
            surface = surface.name,
            controls = controls,
            nodesScanned = nodes.size,
            unaddressable = unaddressable,
            capturedAtMs = atMs,
        )
    }

    /**
     * Distance up to the nearest ancestor advertising CLICK, or null when the node is clickable itself
     * or nothing above it is.
     *
     * Followed through [ProbedNode.parentIndex], not guessed from ordering. The distance returned is a
     * difference of true tree depths, so it stays honest even when the levels in between were not
     * interactive and therefore never recorded.
     */
    private fun nearestClickableAncestor(
        nodes: List<ProbedNode>,
        index: Int,
    ): Int? {
        val node = nodes[index]
        if (NodeAction.CLICK in node.actions) return null
        var cursor = node.parentIndex
        while (cursor != null) {
            val ancestor = nodes[cursor]
            if (NodeAction.CLICK in ancestor.actions) return node.depth - ancestor.depth
            cursor = ancestor.parentIndex
        }
        return null
    }

    private fun control(
        node: ProbedNode,
        ancestorDepth: Int?,
    ): DiscoveredControl {
        val raw = node.label?.takeIf { it.isNotBlank() }
        val tooLong = raw != null && raw.length > MAX_LABEL_CHARS
        return DiscoveredControl(
            viewId = node.viewId,
            className = node.className,
            label = if (tooLong) fingerprint(raw) else raw,
            labelRedacted = tooLong,
            actions = node.actions,
            clickableAncestorDepth = ancestorDepth,
            visibleToUser = node.visibleToUser,
            enabled = node.enabled,
        )
    }

    /** Length plus a short one-way hash — enough to tell two long values apart, never to read either. */
    private fun fingerprint(value: String): String = "${value.length} chars · ${Redaction.hash(value)}"
}
