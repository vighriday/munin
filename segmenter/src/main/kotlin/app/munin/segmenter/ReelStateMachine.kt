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
 * Debounced against jitter: a reel-enter is confirmed only after content stays stable past
 * `enterStabilityMs`, and micro-scrolls right after landing don't close the span. Rapid
 * skips therefore don't emit phantom reels.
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
     * (a swipe away, the reel's content disappearing, or leaving the feed), else null.
     */
    fun onEvent(event: RawEvent): WatchSpan? =
        when (event) {
            is RawEvent.ContentAppeared -> onContent(event)
            is RawEvent.FrameSampled -> onFrame(event)
            is RawEvent.Scroll -> onScroll(event)
            is RawEvent.Interaction -> onInteraction(event)
            is RawEvent.WindowChanged -> onWindowChanged(event)
            is RawEvent.Sensor -> onSensor(event)
            is RawEvent.Notification -> null // annotates the session; not a boundary here
        }

    /** Force-close any open reel (screen off, capture stop, session end). */
    fun flush(at: Instant): WatchSpan? = segment?.let { close(it, at, exitVelocity = 0f) }

    private fun onContent(event: RawEvent.ContentAppeared): WatchSpan? {
        val current = segment
        if (current != null && current.contentHash != event.contentHash) {
            // Different content arrived. Decide by elapsed watch time, NOT by DWELL state: in
            // production no frames are sampled, so a reel is never promoted to DWELL and is normally
            // closed by a Scroll — a different-hash arrival must still be judged by real dwell.
            val watchedMs = event.at.toEpochMilli() - current.enterAt.toEpochMilli()
            return if (watchedMs >= config.enterStabilityMs) {
                // The prior reel was actually watched → close it (real span), open the new one.
                val closed = close(current, event.at, exitVelocity = 0f)
                openSegment(event)
                closed
            } else {
                // Content flicked past before it stabilized (or a boundary-key re-render): replace the
                // open segment with no span so churn never mints a phantom reel.
                openSegment(event)
                null
            }
        }
        if (current == null) {
            openSegment(event)
        } else {
            // Same content re-asserted → confirms stability, promotes PENDING_ENTER to DWELL.
            confirmDwellIfStable(event.at)
        }
        return null
    }

    private fun onFrame(event: RawEvent.FrameSampled): WatchSpan? {
        val current = segment ?: return null
        current.frames += event.frame
        confirmDwellIfStable(event.at)
        current.observePerceptualHash(event.perceptualHash)
        return null
    }

    private fun onScroll(event: RawEvent.Scroll): WatchSpan? {
        val current = segment ?: return null
        // Debounce micro-scrolls immediately after landing (jitter, not an intentional swipe).
        if (event.at.toEpochMilli() - current.enterAt.toEpochMilli() < config.exitDebounceMs) {
            return null
        }
        return close(current, event.at, exitVelocity = event.velocity)
    }

    private fun onInteraction(event: RawEvent.Interaction): WatchSpan? {
        segment?.interactions?.add(event.kind)
        return null
    }

    private fun onWindowChanged(event: RawEvent.WindowChanged): WatchSpan? {
        // Leaving the feed app closes any open reel and returns to Idle.
        val current =
            segment ?: run {
                state = State.IDLE
                return null
            }
        return close(current, event.at, exitVelocity = 0f)
    }

    private fun onSensor(event: RawEvent.Sensor): WatchSpan? {
        val current = segment ?: return null
        current.observeStillness(event.motion, event.screenOn)
        // Screen off ends the view.
        return if (!event.screenOn) close(current, event.at, exitVelocity = 0f) else null
    }

    private fun openSegment(event: RawEvent.ContentAppeared) {
        segment =
            OpenSegment(
                enterAt = event.at,
                sourceApp = event.sourceApp,
                contentHash = event.contentHash,
                creatorHandle = event.node?.creatorHandle,
                captionText = event.node?.captionText,
                isAd = event.node?.isAd ?: false,
            )
        state = State.PENDING_ENTER
    }

    private fun confirmDwellIfStable(now: Instant) {
        val current = segment ?: return
        if (state == State.PENDING_ENTER &&
            now.toEpochMilli() - current.enterAt.toEpochMilli() >= config.enterStabilityMs
        ) {
            state = State.DWELL
        }
    }

    private fun close(
        seg: OpenSegment,
        exitAt: Instant,
        exitVelocity: Float,
    ): WatchSpan {
        segment = null
        state = State.EXITED
        val dwellMs = (exitAt.toEpochMilli() - seg.enterAt.toEpochMilli()).coerceAtLeast(0)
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
            exitAt = exitAt,
            dwellMs = dwellMs,
            loopCount = loopCount,
            wasReplayed = replayed,
            interacted = interacted,
            interactions = seg.interactions.toSet(),
            exitVelocity = exitVelocity,
            contentHash = seg.contentHash,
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
        val creatorHandle: String?,
        val captionText: String?,
        val isAd: Boolean,
    ) {
        val frames = mutableListOf<FrameRef>()
        val interactions = mutableSetOf<InteractionKind>()
        var loopCount: Int = 0
            private set

        private val hashHistory = mutableListOf<String>()
        private var motionSum = 0f
        private var motionCount = 0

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
