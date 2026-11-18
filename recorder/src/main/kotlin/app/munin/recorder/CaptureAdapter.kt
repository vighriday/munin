package app.munin.recorder

import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.recorder.action.ProbedNode

/**
 * The capture **SPI**. Each short-form app has an adapter that turns a device-agnostic
 * [CaptureSnapshot] (the structured node tree the Recorder harvested) into a
 * [ReelObservation] — but **only when it positively recognizes a Reel/Short player
 * surface**. Feed, Stories, DMs, search, profile → the adapter returns `null` and nothing
 * is captured (fail-closed privacy). Adapters are a versioned, sandboxed
 * plugin family so a single-app UI change can't destabilise the core.
 *
 * The SPI lives in `:recorder` (not `:recorder-adapters`) so the Recorder can dispatch to it
 * without depending on the adapter implementations — adapters depend on the Recorder, never
 * the reverse. Adapters are pure functions of the snapshot → unit-testable with no device.
 */
interface CaptureAdapter {
    val manifest: AdapterManifest

    fun supports(sourceApp: SourceApp): Boolean

    /**
     * Structured fields for a recognized Reel/Short player surface, or `null` if this
     * snapshot is not a capturable reel (wrong surface, or nothing extractable).
     */
    fun observe(snapshot: CaptureSnapshot): ReelObservation?
}

/** Identity + capability descriptor for a [CaptureAdapter]. */
data class AdapterManifest(
    val id: String,
    val version: Int,
    val supportedApps: Set<SourceApp>,
)

/** The a11y event class that produced a snapshot — drives boundary vs. content-update logic. */
enum class A11yEventType { SCROLLED, WINDOW_CONTENT, WINDOW_STATE, CONTENT_APPEARED, OTHER }

/**
 * One node's readable surface from the accessibility tree. `viewId` is the resource id
 * (`com.instagram.android:id/clips_author_username`) when the app exposes it (Instagram does;
 * YouTube largely does not, so meaning lives in [contentDesc]).
 */
data class NodeField(
    val viewId: String?,
    val text: String? = null,
    val contentDesc: String? = null,
    val className: String? = null,
    /**
     * Whether the framework reported this node as actually visible to the user. Instagram mounts
     * every bottom-nav tab (Reels, Direct/inbox, Feed, Search) in ONE window, so a raw tree harvest
     * carries the offscreen DM/feed chrome on every reel frame — which made the surface gate deny
     * every reel as chat. Harvest keeps only visible nodes so the gate judges what is ON SCREEN.
     * Defaults true so pure-fixture tests (which don't set it) behave as "on screen".
     */
    val visibleToUser: Boolean = true,
) {
    /** The most meaningful string this node carries (text preferred, else content-description). */
    val value: String? get() = text?.takeIf { it.isNotBlank() } ?: contentDesc?.takeIf { it.isNotBlank() }
}

/**
 * A device-agnostic snapshot of what the Recorder observed at one instant: the structured
 * node tree plus context. Keeping capture behind this type is what lets adapters be unit-tested
 * with recorded fixtures and no device (recorded node dumps become test fixtures directly).
 */
data class CaptureSnapshot(
    val sourceApp: SourceApp,
    val packageName: String,
    val eventType: A11yEventType,
    val fields: List<NodeField>,
    val timestampMs: Long,
    val sessionId: SessionId,
    /**
     * Interactive nodes seen on the same walk, for the read-only action inventory the God View shows.
     *
     * Separate from [fields] because the two answer different questions and filter differently: a
     * field is recorded when it carries text a person could read, a control when it advertises an
     * action — an icon button has the second and not the first. Defaults empty so every existing
     * fixture and adapter test is unaffected.
     *
     * Like [fields], this travels through the pipeline before the surface gate has ruled, and is
     * discarded unread when the gate denies. Nothing here is persisted.
     */
    val controls: List<ProbedNode> = emptyList(),
) {
    /** First field whose view-id ends with [suffix] (ids are package-qualified). */
    fun byViewIdSuffix(suffix: String): NodeField? = fields.firstOrNull { it.viewId?.substringAfterLast('/') == suffix }

    /** First field whose content-description or text starts with [prefix] (case-insensitive). */
    fun byValuePrefix(prefix: String): NodeField? =
        fields.firstOrNull { f -> f.value?.startsWith(prefix, ignoreCase = true) == true }

    /** Any view-id in the tree ends with one of [suffixes] — a cheap surface fingerprint. */
    fun hasAnyViewId(vararg suffixes: String): Boolean =
        fields.any { f -> f.viewId?.substringAfterLast('/')?.let { it in suffixes } == true }
}

/**
 * The structured result of recognizing a reel/short. Everything is
 * nullable except identity/boundary — an adapter surfaces exactly what the app exposed and no
 * more. [boundaryKey] is a stable per-reel identity (creator+caption hash) so the Segmenter can
 * tell "same reel" from "new reel" across a burst of events.
 */
data class ReelObservation(
    val sourceApp: SourceApp,
    val sessionId: SessionId,
    val atMs: Long,
    val creatorHandle: String? = null,
    val caption: String? = null,
    val likeCount: Int? = null,
    val commentCount: Int? = null,
    val saveCount: Int? = null,
    val repostCount: Int? = null,
    val music: String? = null,
    val isBoundary: Boolean = false,
    val boundaryKey: String? = null,
    val watchedSeconds: Int? = null,
    val totalSeconds: Int? = null,
    /** Adapter-flagged sensitive surface (e.g. a DM/comment overlay slipped in) — suppress capture. */
    val isSensitive: Boolean = false,
)
