package app.munin.segmenter

import app.munin.core.model.FrameRef
import app.munin.core.model.InteractionKind
import app.munin.core.model.RawEvent
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import java.time.Instant

/**
 * The reel enter/dwell/loop/exit state machine.
 * A single-consumer actor: feed it [RawEvent]s in order via [onEvent]; it maintains one
 * in-progress segment and returns a finalized [WatchSpan] the instant a reel closes (else
 * null). No locks — all mutation is on the calling thread, which makes loop-detection and
 * dwell timing trivial to reason about and to test with synthetic streams.
 *
 * Dwell is active time, kept by a [WatchClock]: time with the player off screen, and time paused on
 * it, is not watch time. A reel closes when a different reel is seen, at the moment it was last seen.
 * A scroll only marks a possible exit, because a swipe that snaps back, or a long caption being
 * scrolled, leaves the same reel on screen. The same reel coming back within
 * [SegmenterConfig.resumeWindowMs] resumes its viewing instead of counting as a second one.
 *
 * Debounced against jitter: content that leaves before `enterStabilityMs` of watch time mints no
 * span, so rapid skips don't emit phantom reels.
 */
class ReelStateMachine(
    private val sessionId: SessionId,
    private val config: SegmenterConfig = SegmenterConfig.DEFAULT,
    private val scorer: AttentionScorer = AttentionScorer(config),
    private val idFactory: () -> WatchSpanId = { WatchSpanId.new() },
) {
    private enum class State { IDLE, PENDING_ENTER, DWELL, EXITED }

    private var state: State = State.IDLE
    private var segment: OpenSegment? = null

    /** True while a reel is actively being watched (for the God View's live state). */
    val isDwelling: Boolean get() = state == State.DWELL

    /**
     * Advance the machine by one event. Returns a [WatchSpan] iff this event closed a reel
     * (a different reel on screen, leaving the feed, or the screen going off), else null.
     */
    fun onEvent(event: RawEvent): WatchSpan? =
        when (event) {
            is RawEvent.PlayerSeen -> onSeen(event)
            // Settled content from a provider with no player readings: a sighting without a position.
            is RawEvent.ContentAppeared ->
                onSeen(RawEvent.PlayerSeen(event.at, event.sourceApp, event.contentHash, event.node))
            is RawEvent.PlayerLost -> onLost()
            is RawEvent.PlayerInFront -> onInFront(event)
            is RawEvent.FrameSampled -> onFrame(event)
            is RawEvent.Scroll -> onScroll(event)
            is RawEvent.Interaction -> onInteraction(event)
            is RawEvent.WindowChanged -> onWindowChanged(event)
            is RawEvent.Sensor -> onSensor(event)
            is RawEvent.Notification -> null // annotates the session; not a boundary here
        }

    /**
     * Force-close any open reel (screen off, capture stop, session end). A reel still on screen is
     * counted up to [at]; one already off screen closes where it was last seen.
     */
    fun flush(at: Instant): WatchSpan? =
        segment?.let { current ->
            current.clock.inFront(at.toEpochMilli())
            close(current)
        }

    private fun onSeen(event: RawEvent.PlayerSeen): WatchSpan? {
        val atMs = event.at.toEpochMilli()
        val current = segment
        if (current == null) {
            openSegment(event)
            return null
        }
        val sameReel = current.contentHash == event.contentHash
        if (sameReel && !current.clock.awayLongerThan(atMs, config.resumeWindowMs)) {
            current.clock.seen(atMs, event.progressSeconds)
            current.refine(event)
            // Still the same reel after a scroll: the swipe snapped back, so the possible exit is void.
            if (current.exitMarkMs?.let { atMs > it } == true) current.clearExitMark()
            confirmDwellIfStable()
            return null
        }
        // A different reel is on screen, or this one is back after the resume window: the open reel ends.
        // Unmarked and still on screen, it was watched until now; after a scroll it ended when the swipe began.
        if (current.exitMarkMs == null) current.clock.inFront(atMs)
        val closed = if (current.clock.dwellMs >= config.enterStabilityMs) close(current) else null
        // A reel that left before it stabilized (a fly-by or a key re-render) is replaced without a span.
        openSegment(event)
        return closed
    }

    private fun onLost(): WatchSpan? {
        segment?.clock?.lost()
        return null
    }

    private fun onInFront(event: RawEvent.PlayerInFront): WatchSpan? {
        val current = segment ?: return null
        // After a scroll the reel on screen is unknown until the next reading, so the clock waits for it.
        if (current.exitMarkMs == null) current.clock.inFront(event.at.toEpochMilli())
        confirmDwellIfStable()
        return null
    }

    private fun onFrame(event: RawEvent.FrameSampled): WatchSpan? {
        val current = segment ?: return null
        current.frames += event.frame
        current.clock.inFront(event.at.toEpochMilli())
        confirmDwellIfStable()
        current.observePerceptualHash(event.perceptualHash)
        return null
    }

    private fun onScroll(event: RawEvent.Scroll): WatchSpan? {
        val current = segment ?: return null
        // The reel was on screen when the swipe began. A second scroll before any new reading cannot
        // prove that again, so only the first one moves the clock; the latest one is the possible exit.
        if (current.exitMarkMs == null) current.clock.scrolled(event.at.toEpochMilli())
        current.markExit(event.at.toEpochMilli(), event.velocity)
        return null
    }

    private fun onInteraction(event: RawEvent.Interaction): WatchSpan? {
        segment?.interactions?.add(event.kind)
        return null
    }

    private fun onWindowChanged(event: RawEvent.WindowChanged): WatchSpan? {
        // Leaving the feed app closes any open reel and returns to Idle.
        if (segment == null) state = State.IDLE
        return flush(event.at)
    }

    private fun onSensor(event: RawEvent.Sensor): WatchSpan? {
        val current = segment ?: return null
        current.observeStillness(event.motion, event.screenOn)
        // Screen off ends the view.
        return if (!event.screenOn) flush(event.at) else null
    }

    private fun openSegment(event: RawEvent.PlayerSeen) {
        segment =
            OpenSegment(
                enterAt = event.at,
                sourceApp = event.sourceApp,
                contentHash = event.contentHash,
                fingerprint = event.fingerprint,
                creatorHandle = event.node?.creatorHandle,
                captionText = event.node?.captionText,
                isAd = event.node?.isAd ?: false,
                clock =
                    WatchClock(
                        startMs = event.at.toEpochMilli(),
                        progressSeconds = event.progressSeconds,
                        idleStopMs = config.idleStopMs,
                        progressStallMs = config.progressStallMs,
                    ),
            )
        state = State.PENDING_ENTER
    }

    private fun confirmDwellIfStable() {
        val current = segment ?: return
        if (state == State.PENDING_ENTER && current.clock.dwellMs >= config.enterStabilityMs) {
            state = State.DWELL
        }
    }

    private fun close(seg: OpenSegment): WatchSpan {
        segment = null
        state = State.EXITED
        val dwellMs = seg.clock.dwellMs
        val exitVelocity = seg.exitVelocity
        val loopCount = seg.loopCount
        val replayed = loopCount > 0
        val interacted = seg.interactions.isNotEmpty()
        val stillness = seg.stillness()
        val attention =
            scorer.score(
                dwellMs = dwellMs,
                loopCount = loopCount,
                wasReplayed = replayed,
                interacted = interacted,
                exitVelocity = exitVelocity,
                deviceStillness = stillness,
            )
        return WatchSpan(
            id = idFactory(),
            sessionId = sessionId,
            sourceApp = seg.sourceApp,
            enterAt = seg.enterAt,
            exitAt = Instant.ofEpochMilli(seg.clock.lastSeenMs),
            dwellMs = dwellMs,
            loopCount = loopCount,
            wasReplayed = replayed,
            interacted = interacted,
            interactions = seg.interactions.toSet(),
            exitVelocity = exitVelocity,
            contentHash = seg.fingerprint,
            creatorHandle = seg.creatorHandle,
            captionText = seg.captionText,
            isAd = seg.isAd,
            frames = seg.frames.toList(),
            attention = attention,
        )
    }

    /** Mutable accumulator for the reel currently being watched. */
    private class OpenSegment(
        val enterAt: Instant,
        val sourceApp: SourceApp,
        val contentHash: String,
        var fingerprint: String?,
        var creatorHandle: String?,
        var captionText: String?,
        val isAd: Boolean,
        val clock: WatchClock,
    ) {
        /**
         * A later reading of this reel. The producer of the reading decides identity, so its latest
         * fingerprint stands, and a creator or caption it now shows (a late caption, the rest of one
         * the user expanded) replaces the earlier one.
         */
        fun refine(event: RawEvent.PlayerSeen) {
            fingerprint = event.fingerprint
            event.node?.creatorHandle?.let { creatorHandle = it }
            event.node?.captionText?.let { captionText = it }
        }

        val frames = mutableListOf<FrameRef>()
        val interactions = mutableSetOf<InteractionKind>()
        var loopCount: Int = 0
            private set

        /** When the last scroll on this reel began, while no later reading has shown the reel again. */
        var exitMarkMs: Long? = null
            private set

        /** The speed of the swipe that ended the reel, or 0 when it ended without one. */
        var exitVelocity: Float = 0f
            private set

        private val hashHistory = mutableListOf<String>()
        private var motionSum = 0f
        private var motionCount = 0

        fun markExit(
            atMs: Long,
            velocity: Float,
        ) {
            exitMarkMs = atMs
            exitVelocity = velocity
        }

        fun clearExitMark() {
            exitMarkMs = null
            exitVelocity = 0f
        }

        /**
         * Loop detection: a perceptual hash we've seen before *reappearing* after other
         * frames means the video's content period repeated — the user watched it again.
         * Each such reappearance increments the loop count.
         */
        fun observePerceptualHash(hash: String) {
            val priorIndex = hashHistory.indexOf(hash)
            val repeatedAfterOthers = priorIndex >= 0 && priorIndex < hashHistory.lastIndex
            if (repeatedAfterOthers) loopCount++
            hashHistory += hash
        }

        fun observeStillness(
            motion: Float,
            screenOn: Boolean,
        ) {
            if (!screenOn) return
            motionSum += motion
            motionCount++
        }

        /** Stillness in 0..1 (1 = perfectly still) from mean motion; 0.5 when unknown. */
        fun stillness(): Float {
            if (motionCount == 0) return DEFAULT_STILLNESS
            val meanMotion = motionSum / motionCount
            return (1f - meanMotion).coerceIn(0f, 1f)
        }

        private companion object {
            const val DEFAULT_STILLNESS = 0.5f
        }
    }
}
