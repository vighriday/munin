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
 * - A boundary observation whose [ReelObservation.boundaryKey] differs from the last one →
 *   [RawEvent.ContentAppeared] (opens a new reel, carrying creator + caption).
 * - A SCROLLED event → [RawEvent.Scroll] (closes the current reel; a11y gives no true velocity, so
 *   a nominal value is used — boundary detection is content-based, not velocity-based).
 *
 * The caller tracks `lastBoundaryKey` across calls (the service holds it) so we only mint a
 * ContentAppeared on an actual reel change, not on every content update for the same reel.
 *
 * Current scope: this bridge emits ONLY ContentAppeared + Scroll. It does NOT emit [RawEvent.Interaction]
 * (that needs cross-observation state to detect a *rising* like/save count) nor [RawEvent.FrameSampled]
 * (that needs frame sampling / MediaProjection). Engagement counts the adapter parsed are carried on
 * the observation but are not yet turned into attention signals — deferred, not silently claimed.
 */
internal class ObservationToRawEvent {
    fun toEvents(
        observation: ReelObservation,
        eventType: A11yEventType,
        lastBoundaryKey: String?,
    ): List<RawEvent> {
        val at = Instant.ofEpochMilli(observation.atMs)
        val app = observation.sourceApp
        val out = mutableListOf<RawEvent>()

        val isNewReel =
            observation.isBoundary &&
                observation.boundaryKey != null &&
                observation.boundaryKey != lastBoundaryKey
        if (isNewReel) {
            out +=
                RawEvent.ContentAppeared(
                    at = at,
                    sourceApp = app,
                    contentHash = observation.boundaryKey!!,
                    node =
                        NodeSnapshot(
                            creatorHandle = observation.creatorHandle,
                            captionText = observation.caption,
                            isAd = false,
                        ),
                )
        }

        if (eventType == A11yEventType.SCROLLED) {
            out += RawEvent.Scroll(at = at, sourceApp = app, dx = 0, dy = -1, velocity = NOMINAL_SCROLL_VELOCITY)
        }
        return out
    }

    /** The boundary key to remember after processing this observation (for the next call). */
    fun nextBoundaryKey(
        observation: ReelObservation,
        lastBoundaryKey: String?,
    ): String? = observation.boundaryKey ?: lastBoundaryKey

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
