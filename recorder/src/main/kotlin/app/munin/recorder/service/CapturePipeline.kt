package app.munin.recorder.service

import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.model.WatchSpan
import app.munin.observability.DeviceInfo
import app.munin.observability.TelemetryBus
import app.munin.observability.action.ActionInventoryHolder
import app.munin.observability.heartbeat
import app.munin.observability.model.ComponentType
import app.munin.observability.reportIdentity
import app.munin.recorder.AdapterRegistry
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.Surface
import app.munin.recorder.SurfaceClassifier
import app.munin.recorder.action.ActionInventoryProbe
import app.munin.recorder.internal.ObservationToRawEvent
import app.munin.recorder.internal.SensitiveSurfaceGuard
import app.munin.recorder.internal.SessionTracker
import app.munin.segmenter.Segmenter
import app.munin.segmenter.WatchSpanSink
import app.munin.vault.CaptureSession
import app.munin.vault.SessionRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import javax.inject.Inject

/**
 * What capture does with each harvested screen, with no Android in it: session tracking, the
 * fail-closed surface gates, adapter dispatch, the observation to RawEvent bridge, the Segmenter and the
 * hand-off of every closed reel. The accessibility service only harvests and queues; this class decides.
 *
 * Every entry point takes [mutex], so the snapshot loop and the Stop or screen-off flush never touch
 * the session state at the same time even though they run in different coroutines.
 */
class CapturePipeline(
    private val registry: AdapterRegistry,
    private val segmenter: Segmenter,
    private val spanSink: WatchSpanSink,
    private val sessionRepository: SessionRepository,
    private val telemetry: TelemetryBus,
    private val actionInventory: ActionInventoryHolder,
    private val clock: MuninClock,
    private val logger: MuninLogger,
) {
    @Inject
    constructor(
        registry: AdapterRegistry,
        segmenter: Segmenter,
        spanPipeline: SpanPipeline,
        sessionRepository: SessionRepository,
        telemetry: TelemetryBus,
        actionInventory: ActionInventoryHolder,
        clock: MuninClock,
        logger: MuninLogger,
    ) : this(
        registry = registry,
        segmenter = segmenter,
        spanSink = WatchSpanSink { span -> spanPipeline.process(span) },
        sessionRepository = sessionRepository,
        telemetry = telemetry,
        actionInventory = actionInventory,
        clock = clock,
        logger = logger,
    )

    private val mutex = Mutex()
    private val sessions = SessionTracker()
    private val bridge = ObservationToRawEvent()
    private var lastBoundaryKey: String? = null
    private var lastForegroundPackage: String? = null
    private var eventCount = 0L
    private var deniedCount = 0L

    /** One harvested screen: session, sensitive guard, adapter, bridge, Segmenter, then the Vault. */
    suspend fun process(snapshot: CaptureSnapshot) {
        mutex.withLock { processLocked(snapshot) }
    }

    /**
     * Force-close the open session (Stop or screen-off) using the real current time. Flushes the open
     * reel's span through the Segmenter and marks the session ended, so the last reel is persisted and no
     * stale session is left open to be closed later with a wrong, future timestamp.
     */
    suspend fun flush() {
        mutex.withLock { flushLocked() }
    }

    private suspend fun flushLocked() {
        val ended = sessions.end() ?: return
        val nowMs = clock.now().toEpochMilli()
        segmenter.endSession(ended.id, Instant.ofEpochMilli(nowMs))?.let { spanSink.onSpan(it) }
        sessionRepository.end(ended.id, nowMs)
        lastBoundaryKey = null
        logger.i(TAG, "session force-closed (stop/screen-off) session=${ended.id.value}")
    }

    private suspend fun processLocked(snapshot: CaptureSnapshot) {
        eventCount++
        reportIdentityIfChanged(snapshot)

        // Fail-closed gate 1 (PRIMARY): must be an unambiguous Reel/Short PLAYER.
        // Any chat/comment/story/feed marker — or a player tree that ALSO carries a chat marker —
        // is denied here, before a single field is read for content. This is the leak-killer.
        val surface = SurfaceClassifier.classify(snapshot)
        // Verdict-only diagnostic: logs the STRUCTURAL decision (package + surface enum + node count),
        // never any captured text — safe by the same rule as the redacted diagnostic mode. Lets an
        // on-device acceptance run see the gate working instead of guessing from an encrypted DB.
        logger.d(
            TAG,
            "gate ${snapshot.packageName} -> ${surface.name} (n=${snapshot.fields.size}, ${snapshot.eventType})",
        )
        if (surface != Surface.REEL_PLAYER) {
            reportDeniedSurface(surface)
            return
        }
        // Fail-closed gate 2 (SECONDARY): even on a player, a password/OTP/keyboard field ⇒ deny.
        if (SensitiveSurfaceGuard.isSensitive(snapshot)) {
            logger.d(TAG, "gate ${snapshot.packageName} -> REEL_PLAYER but SENSITIVE field ⇒ denied")
            return
        }

        // Read-only action inventory for the God View: what this reel ADVERTISES it can do. Published
        // only here, downstream of BOTH gates, so it can never describe a surface capture itself
        // refused — a denied snapshot returns above and its controls are discarded unread. The probe
        // re-checks the surface too; that is defense in depth for any future caller reaching it by a
        // different path, not duplication of this gate.
        actionInventory.publish(
            ActionInventoryProbe.inventory(
                sourceApp = snapshot.sourceApp,
                surface = surface,
                nodes = snapshot.controls,
                atMs = snapshot.timestampMs,
            ),
        )

        val tick = sessions.onEvent(snapshot.sourceApp, snapshot.timestampMs)
        tick.previousEnded?.let { ended ->
            // Close the previous session's open reel + mark the session ended.
            segmenter.endSession(ended.id, Instant.ofEpochMilli(snapshot.timestampMs))?.let { spanSink.onSpan(it) }
            sessionRepository.end(ended.id, snapshot.timestampMs)
            lastBoundaryKey = null
        }
        if (tick.started) {
            logger.i(TAG, "session start ${tick.session.id.value} app=${snapshot.sourceApp.name}")
            sessionRepository.start(
                CaptureSession(
                    id = tick.session.id,
                    sourceApp = snapshot.sourceApp,
                    packageName = snapshot.packageName,
                    startedAtMs = snapshot.timestampMs,
                    endedAtMs = null,
                    reelCount = 0,
                ),
            )
        }

        val adapter = registry.adapterFor(snapshot.sourceApp)
        if (adapter == null) {
            logger.d(TAG, "no adapter for ${snapshot.sourceApp.name}")
            return
        }
        val observation = adapter.observe(snapshot.copy(sessionId = tick.session.id))
        if (observation == null) {
            logger.d(TAG, "adapter returned null (not a recognized reel) for ${snapshot.packageName}")
            return
        }
        if (observation.isSensitive) {
            logger.d(TAG, "observation flagged sensitive ⇒ dropped")
            return
        }

        val events = bridge.toEvents(observation, snapshot.eventType, lastBoundaryKey)
        lastBoundaryKey = bridge.nextBoundaryKey(observation, lastBoundaryKey)
        events.forEach { raw ->
            segmenter.onEvent(tick.session.id, raw)?.let {
                logger.i(TAG, "span closed ⇒ ingest (session=${tick.session.id.value})")
                ingest(it)
            }
        }

        maybeHeartbeat(snapshot.sourceApp.name)
    }

    /**
     * Persist a closed reel to the Vault, run realtime extraction so a Memory Object actually exists,
     * then schedule the deferred ML upgrade. The sink never throws, so one failure never stalls capture.
     */
    private suspend fun ingest(span: WatchSpan) {
        spanSink.onSpan(span)
    }

    /** Honest telemetry that the fail-closed gate refused a surface (throttled). The God View shows
     *  "denied N (last: DM)" so the user can see the gate working, not just silence. */
    private fun reportDeniedSurface(surface: Surface) {
        if (surface == Surface.REEL_PLAYER) return
        deniedCount++
        if (deniedCount % HEARTBEAT_EVERY != 0L) return
        telemetry.heartbeat(
            ComponentType.ACCESSIBILITY_SERVICE,
            "a11y",
            clock.now(),
            mapOf("deniedSurfaces" to deniedCount.toString(), "lastDenied" to surface.name),
        )
    }

    private fun maybeHeartbeat(appName: String) {
        if (eventCount % HEARTBEAT_EVERY != 0L) return
        telemetry.heartbeat(
            ComponentType.ACCESSIBILITY_SERVICE,
            "a11y",
            clock.now(),
            mapOf("events" to eventCount.toString(), "app" to appName),
        )
    }

    private fun reportIdentityIfChanged(snapshot: CaptureSnapshot) {
        if (snapshot.packageName == lastForegroundPackage) return
        lastForegroundPackage = snapshot.packageName
        val adapter = registry.adapterFor(snapshot.sourceApp)
        telemetry.reportIdentity(
            DeviceInfo(
                sessionId = sessions.current?.id?.value,
                foregroundApp = snapshot.sourceApp.name,
                foregroundPackage = snapshot.packageName,
                activeAdapter = adapter?.manifest?.id,
                adapterVersion = adapter?.manifest?.version?.toString(),
            ),
            clock.now(),
        )
    }

    private companion object {
        const val TAG = "MuninA11y"
        const val HEARTBEAT_EVERY = 25L
    }
}
