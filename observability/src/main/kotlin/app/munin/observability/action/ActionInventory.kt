package app.munin.observability.action

import app.munin.core.model.SourceApp

/**
 * What the app on screen advertises it can do — **read, never performed**.
 *
 * This is the discovery half of the automation question. A build-enforced ban
 * quarantines the acting half: no `dispatchGesture`, no `performAction(ACTION_CLICK)`, nowhere in the
 * binary. Nothing here changes that. What it does change is that "would tapping Like even work?" stops
 * being a guess and becomes a question the device can answer, which is the only honest way to design
 * the acting half if it is ever built — the alternative is hardcoding view ids nobody has verified.
 *
 * The guarantee is structural, not a matter of discipline. Every type in this file is plain data:
 * there is no `AccessibilityNodeInfo` in any of them and no way to obtain one from them. A caller
 * holding an [ActionInventory] has a *description* of a control and no handle to it, so no amount of
 * downstream code can turn this into a tap without going back to the live tree — which is a change
 * that would have to be reviewed on its own merits rather than arriving as a side effect.
 *
 * Lives in `:observability` rather than `:recorder` because the God View renders it and features read
 * subsystem domain surfaces, not the recorder. `:recorder` already depends on this module, so the
 * probe that produces these can sit next to the capture gate it reuses.
 */
data class ActionInventory(
    val sourceApp: SourceApp,
    /**
     * The capture gate's verdict, as its enum name.
     *
     * A diagnostic token, kept as a string so this module needs no dependency on `:recorder` — and
     * left untranslated for the same reason every other token on the God View is: it must match what
     * the logs and the audit export say.
     */
    val surface: String,
    /** Controls that are addressable: they advertise an action AND have an id or a label to aim at. */
    val controls: List<DiscoveredControl>,
    /** Every node the walk saw, so a short [controls] list reads as "few controls", not "walk failed". */
    val nodesScanned: Int,
    /**
     * Nodes that advertise an action but carry neither a view id nor a label.
     *
     * Reported rather than dropped silently: a panel that showed 3 of 11 actionable nodes and said
     * nothing would read as "Instagram exposes 3 things", which is a different and wrong claim.
     */
    val unaddressable: Int,
    val capturedAtMs: Long,
    /** Set when the surface gate refused. Non-null means [controls] is empty *by policy*, not by absence. */
    val deniedReason: String? = null,
) {
    val isEmpty: Boolean get() = controls.isEmpty()

    /** True before anything has been observed, as opposed to observed-and-empty. */
    val neverObserved: Boolean get() = capturedAtMs == 0L && nodesScanned == 0 && deniedReason == null

    companion object {
        const val SURFACE_NONE = "NONE"

        /**
         * Nothing has been observed yet. Distinct from a denied inventory: this is "no reel has been on
         * screen", not "a reel was on screen and we refused to look".
         */
        val NONE =
            ActionInventory(
                sourceApp = SourceApp.UNKNOWN,
                surface = SURFACE_NONE,
                controls = emptyList(),
                nodesScanned = 0,
                unaddressable = 0,
                capturedAtMs = 0L,
            )
    }
}

/**
 * One control the current surface advertises.
 *
 * [viewId] is the durable, non-personal handle — `com.instagram.android:id/like_button` and the like.
 * It is what an adapter would key on, and unlike [label] it does not change with the phone's language.
 */
data class DiscoveredControl(
    val viewId: String?,
    val className: String?,
    /**
     * The node's content-description or text, as the host app wrote it.
     *
     * Localized by that app, so it is shown to help a person recognise the row and must never become
     * the thing an adapter matches on — an English-only match is exactly the class of bug once fixed in
     * the YouTube adapter, where `"Go to channel"` meant non-English YouTube captured nothing, ever.
     * Over-long values are replaced with a fingerprint by the probe.
     */
    val label: String?,
    /** True when [label] was too long to be a control label and was replaced by a length + hash. */
    val labelRedacted: Boolean,
    val actions: Set<NodeAction>,
    /**
     * How far up the tree the nearest CLICK-advertising ancestor is, when this node does not advertise
     * one itself. Null means either the node is clickable itself or nothing above it is.
     *
     * This is the difference between "Like is tappable" and "Like is an image inside something
     * tappable", which is the single most common reason a naive automation taps nothing at all.
     */
    val clickableAncestorDepth: Int?,
    val visibleToUser: Boolean,
    val enabled: Boolean,
) {
    /** Whether an action aimed at this node would have something to land on. */
    val addressable: Boolean get() = NodeAction.CLICK in actions || clickableAncestorDepth != null
}

/**
 * The accessibility actions worth reporting, named rather than left as framework ints.
 *
 * Deliberately a small allowlist. The framework exposes dozens, most of which are focus and
 * text-traversal plumbing that say nothing about what a person could do to a reel, and listing them
 * all would bury the three that matter in noise.
 */
enum class NodeAction {
    CLICK,
    LONG_CLICK,
    SET_TEXT,
    EXPAND,
    COLLAPSE,
    SCROLL_FORWARD,
    SCROLL_BACKWARD,
}
