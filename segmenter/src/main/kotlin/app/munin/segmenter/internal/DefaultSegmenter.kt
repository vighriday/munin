package app.munin.segmenter.internal

import app.munin.core.common.MuninClock
import app.munin.core.model.RawEvent
import app.munin.core.model.SessionId
import app.munin.core.model.WatchSpan
import app.munin.observability.TelemetryBus
import app.munin.observability.data
import app.munin.observability.lifecycle
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.segmenter.ReelStateMachine
import app.munin.segmenter.Segmenter
import app.munin.segmenter.SegmenterConfig
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Per-session [Segmenter]. Keeps one [ReelStateMachine] per active session (a single
 * consumer drives each), and reports to the observability bus: a HEALTHY lifecycle when a
 * session's first event arrives, and a DATA line for every finalized [WatchSpan] carrying
 * its dwell, loops, and attention score — so the God View shows reels being segmented in
 * real time and the audit trail records each one.
 */
@Singleton
internal class DefaultSegmenter
    @Inject
    constructor(
        private val telemetry: TelemetryBus,
        private val clock: MuninClock,
        private val config: SegmenterConfig,
    ) : Segmenter {
        private val machines = ConcurrentHashMap<String, ReelStateMachine>()

        override fun onEvent(
            sessionId: SessionId,
            event: RawEvent,
        ): WatchSpan? {
            val machine =
                machines.getOrPut(sessionId.value) {
                    telemetry.lifecycle(
                        component = ComponentType.SEGMENTER,
                        label = "segmenter",
                        state = HealthState.HEALTHY,
                        now = clock.now(),
                        message = "session ${sessionId.value} started",
                        sessionId = sessionId.value,
                    )
                    ReelStateMachine(sessionId = sessionId, config = config)
                }
            return machine.onEvent(event)?.also { report(it) }
        }

        override fun endSession(
            sessionId: SessionId,
            at: Instant,
        ): WatchSpan? {
            val machine = machines.remove(sessionId.value) ?: return null
            return machine.flush(at)?.also { report(it) }
        }

        private fun report(span: WatchSpan) {
            // The message + attributes here flow into the audit trail, which is user-exportable in
            // PLAINTEXT via the share-sheet. Munin treats raw dwell time / loop counts /
            // attention as top-priority behavioral signals that must NEVER leave the device unencrypted.
            // So the message carries ONLY the coarse, non-identifying bucket — never dwell=Nms /
            // loops=N — and the raw values live only in the redacted-on-export attribute map. The
            // exporter additionally allowlists attribute keys and scrubs the message as defense in depth.
            telemetry.data(
                component = ComponentType.SEGMENTER,
                label = "watchspan",
                now = clock.now(),
                message = "reel segmented (${span.attention.dwellBucket.name})",
                correlationId = span.id.value,
                sessionId = span.sessionId.value,
                attributes =
                    mapOf(
                        "sourceApp" to span.sourceApp.name,
                        "dwellMs" to span.dwellMs.toString(),
                        "loops" to span.loopCount.toString(),
                        "replayed" to span.wasReplayed.toString(),
                        "interacted" to span.interacted.toString(),
                        "attention" to "%.2f".format(span.attention.score),
                        "bucket" to span.attention.dwellBucket.name,
                    ),
            )
        }
    }
