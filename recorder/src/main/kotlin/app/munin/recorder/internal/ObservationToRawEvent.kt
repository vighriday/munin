package app.munin.recorder.internal

import app.munin.core.model.InteractionKind
import app.munin.core.model.NodeSnapshot
import app.munin.core.model.RawEvent
import app.munin.recorder.A11yEventType
import app.munin.recorder.ReelObservation
import java.time.Instant

/**
 * Bridges a [ReelObservation] (+ the a11y event class) into the [RawEvent]s the Segmenter's reel
 * FSM consumes. Pure + deterministic → unit-testable.
 *
 * - A SCROLLED event → [RawEvent.Scroll] first: a possible exit for the reel that was on screen when the
 *   swipe began. It never closes a reel by itself (a11y gives no true velocity, so a nominal value is
 *   used — boundary detection is content-based, not velocity-based).
 * - An observation with a [ReelObservation.boundaryKey] → [RawEvent.PlayerSeen]: a clean reading of the
 *   player on that reel, carrying creator, caption and the player's position when it shows one. Every
 *   reading is reported, not only key changes: the Segmenter decides whether it is the open reel (its
 *   clock keeps running), the open reel coming back (it resumes) or a different reel (the open one ends).
 *
 * Current scope: this bridge does NOT emit [RawEvent.Interaction] (that needs cross-observation state to
 * detect a *rising* like/save count) nor [RawEvent.FrameSampled] (that needs frame sampling /
 * MediaProjection). Engagement counts the adapter parsed are carried on the observation but are not yet
 * turned into attention signals — deferred, not silently claimed.
 */
internal class ObservationToRawEvent {
    fun toEvents(
        observation: ReelObservation,
        eventType: A11yEventType,
    ): List<RawEvent> {
        val at = Instant.ofEpochMilli(observation.atMs)
        val app = observation.sourceApp
        val out = mutableListOf<RawEvent>()

        if (eventType == A11yEventType.SCROLLED) {
            out += RawEvent.Scroll(at = at, sourceApp = app, dx = 0, dy = -1, velocity = NOMINAL_SCROLL_VELOCITY)
        }
        // With a tracked reel the instance id says which reel this is and the boundary key is only its
        // fingerprint; an observation from an adapter alone uses its key for both.
        val key = (observation.reelId ?: observation.boundaryKey)?.takeIf { observation.isBoundary }
        if (key != null) {
            out +=
                RawEvent.PlayerSeen(
                    at = at,
                    sourceApp = app,
                    contentHash = key,
                    node =
                        NodeSnapshot(
                            creatorHandle = observation.creatorHandle,
                            captionText = observation.caption,
                            isAd = false,
                        ),
                    progressSeconds = observation.watchedSeconds,
                    fingerprint = if (observation.reelId != null) observation.boundaryKey else key,
                )
        }
        return out
    }

    private companion object {
        const val NOMINAL_SCROLL_VELOCITY = 1_200f
    }
}

/** Maps a raw interaction hint to the domain enum (used when explicit interaction nodes are seen). */
internal fun interactionOf(label: String): InteractionKind? =
    when (label.lowercase()) {
        "like", "liked" -> InteractionKind.LIKE
        "comment", "commented" -> InteractionKind.COMMENT
        "share", "send", "send post" -> InteractionKind.SHARE
        "save", "saved", "add to saved" -> InteractionKind.SAVE
        "follow", "following" -> InteractionKind.FOLLOW
        else -> null
    }
