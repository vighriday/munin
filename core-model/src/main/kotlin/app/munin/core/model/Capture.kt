package app.munin.core.model

import java.time.Instant

/**
 * The Recorder's normalized input stream. Capture providers emit [RawEvent]s and
 * the Segmenter reasons over this one sealed type, which is what makes each provider independently
 * testable and independently killable.
 *
 * **Implementation status (honest):** only the **accessibility** provider is wired today — it emits
 * [PlayerSeen], [PlayerLost], [PlayerInFront] and [Scroll]. [ContentAppeared] and [WindowChanged] are
 * handled for a provider that reports settled content or window changes, and have no producer in this
 * build. [Interaction] (needs rising-count detection), [FrameSampled] (needs a frame sampler;
 * MediaProjection is deliberately not used, so there are no pixels), [Sensor] (needs a sensor provider),
 * and [Notification] (needs a notification listener) have NO producer yet. The Segmenter already handles
 * all of them (`ReelStateMachine.onFrame`/`onSensor`), so those signals light up the moment a producer is
 * added — they are an extensibility seam, not dead code — but they carry no data in the current
 * a11y-text-only build.
 *
 * Framework-free by design: pixels and node trees are referenced by opaque handle
 * ([FrameRef], [NodeSnapshot]) so this lives in `:core-model` and the Segmenter's logic
 * is exercisable on the JVM with synthetic streams — no Android, no real capture.
 */
sealed interface RawEvent {
    val at: Instant
    val sourceApp: SourceApp

    /**
     * A clean reading of a reel player: the screen passed every gate and shows the reel keyed by
     * [contentHash]. It opens that reel when none is open, keeps the open reel's clock running when it
     * is the same one (resuming it after [PlayerLost]), and ends the open reel when a different one is on
     * screen. [progressSeconds] is the player's own position when it shows one; a position that stops
     * moving stops the clock.
     *
     * [contentHash] says which reel this is; [fingerprint] is what the closed span carries so a later
     * watch of the same content can be matched to it. They are the same unless the producer tracks reel
     * identity itself: then a reading of the open reel may refine the fingerprint, creator and caption,
     * and a reel too weakly identified to match any other watch has no fingerprint at all.
     */
    data class PlayerSeen(
        override val at: Instant,
        override val sourceApp: SourceApp,
        val contentHash: String,
        val node: NodeSnapshot? = null,
        val progressSeconds: Int? = null,
        val fingerprint: String? = contentHash,
    ) : RawEvent

    /** The player left the screen: a refused surface, or another app in front. Pauses the open reel. */
    data class PlayerLost(
        override val at: Instant,
        override val sourceApp: SourceApp,
    ) : RawEvent

    /** The capture app still holds the screen, with no new reading of the player. A present reel's
     *  clock keeps running. */
    data class PlayerInFront(
        override val at: Instant,
        override val sourceApp: SourceApp,
    ) : RawEvent

    /** A scroll/swipe: a possible exit, and `velocity` (px/s) drives exit-velocity → interest inference.
     *  It never closes a reel by itself; a different reel being seen does. */
    data class Scroll(
        override val at: Instant,
        override val sourceApp: SourceApp,
        val dx: Int,
        val dy: Int,
        val velocity: Float,
    ) : RawEvent

    /** The foreground window changed (app enter/exit, feed open/close). */
    data class WindowChanged(
        override val at: Instant,
        override val sourceApp: SourceApp,
        val packageName: String,
    ) : RawEvent

    /** New content settled on screen — a candidate reel boundary. `contentHash` lets the
     *  Segmenter confirm stability (don't mint a span for a reel merely flicked past). */
    data class ContentAppeared(
        override val at: Instant,
        override val sourceApp: SourceApp,
        val contentHash: String,
        val node: NodeSnapshot? = null,
    ) : RawEvent

    /** A sampled frame. `perceptualHash` drives loop detection (a repeating period = replay). */
    data class FrameSampled(
        override val at: Instant,
        override val sourceApp: SourceApp,
        val frame: FrameRef,
        val perceptualHash: String,
    ) : RawEvent

    /** A user interaction (like/share/comment/tap) — a strong "this mattered" signal. */
    data class Interaction(
        override val at: Instant,
        override val sourceApp: SourceApp,
        val kind: InteractionKind,
    ) : RawEvent

    /** Low-rate device context used for attention inference (still-on-table vs in-hand). */
    data class Sensor(
        override val at: Instant,
        override val sourceApp: SourceApp,
        val motion: Float,
        val screenOn: Boolean,
        val headsetConnected: Boolean = false,
    ) : RawEvent

    /** A notification annotated the session / interrupted attention (context, not content). */
    data class Notification(
        override val at: Instant,
        override val sourceApp: SourceApp,
        val category: String,
    ) : RawEvent
}

/** The user actions that count as engagement on a reel. */
enum class InteractionKind { LIKE, SHARE, COMMENT, SAVE, TAP, FOLLOW }

/** Opaque handle to a sampled frame held in the Recorder's ring buffer (bytes never in the domain). */
data class FrameRef(
    val slot: Int,
    val capturedAt: Instant,
)

/** Cheap structured metadata snapshot from the accessibility tree, when the surface exposes it. */
data class NodeSnapshot(
    val creatorHandle: String? = null,
    val captionText: String? = null,
    val isAd: Boolean = false,
)

/**
 * The Recorder's output unit: one reel's attention event, written
 * synchronously on span close. Carries only lightweight signals + references — no OCR/ASR/
 * embeddings (that's the Extractor's job). Handed to the Vault immediately; heavy enrichment
 * is enqueued separately.
 */
data class WatchSpan(
    val id: WatchSpanId,
    val sessionId: SessionId,
    val sourceApp: SourceApp,
    val enterAt: Instant,
    val exitAt: Instant,
    val dwellMs: Long,
    val loopCount: Int,
    val wasReplayed: Boolean,
    val interacted: Boolean,
    val interactions: Set<InteractionKind>,
    val exitVelocity: Float,
    val contentHash: String?,
    val creatorHandle: String? = null,
    val captionText: String? = null,
    val isAd: Boolean = false,
    val frames: List<FrameRef> = emptyList(),
    val attention: AttentionSignals,
    /** The Memory Object this span produced, once extraction links it (null until then). */
    val memoryId: MemoryId? = null,
)

/**
 * Deterministic, explainable attention scoring. Long-dwell / replayed /
 * interacted / still-device reels score higher than fast-skipped ones. `score` is 0–1 and
 * monotonic in dwell (more dwell ⇒ score never decreases, all else equal).
 */
data class AttentionSignals(
    val dwellBucket: DwellBucket,
    val wasReplayed: Boolean,
    val interacted: Boolean,
    val deviceStillness: Float,
    val exitVelocity: Float,
    val score: Float,
) {
    init {
        require(score in 0f..1f) { "attention score must be in 0..1, was $score" }
    }
}

/** Coarse dwell classes — the readable half of the attention signal. */
enum class DwellBucket { SKIPPED, BRIEF, ENGAGED, DEEP }
