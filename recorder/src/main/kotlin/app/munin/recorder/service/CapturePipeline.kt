package app.munin.recorder.service

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.model.RawEvent
import app.munin.core.model.WatchSpan
import app.munin.observability.DeviceInfo
import app.munin.observability.TelemetryBus
import app.munin.observability.action.ActionInventoryHolder
import app.munin.observability.heartbeat
import app.munin.observability.model.ComponentType
import app.munin.observability.reportIdentity
import app.munin.recorder.AdapterRegistry
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.ReelIdentityTracker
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

/**
 * One item of work for the capture consumer, queued in the order it happened. Each carries the capture
 * [generation] it was produced in; anything from an earlier generation is dropped (see [CapturePipeline.flush]).
 */
sealed interface CaptureInput {
    val generation: Long

    /** A harvested screen from one of the capture apps. */
    data class Snapshot(
        val snapshot: CaptureSnapshot,
        override val generation: Long,
    ) : CaptureInput

    /**
     * The presence check that runs every couple of seconds while a sitting is open. It reads only the
     * package of the window in front, never its content; [rootPackage] is null when no window can be read.
     */
    data class PresenceTick(
        val atMs: Long,
        val rootPackage: String?,
        override val generation: Long,
    ) : CaptureInput
}

/**
 * What capture does with each harvested screen, with no Android in it: session tracking, the
 * fail-closed surface gates, adapter dispatch, reel identity, the observation to RawEvent bridge, the
 * Segmenter and the hand-off of every closed reel. The accessibility service only harvests and queues;
 * this class decides.
 *
 * Watch time is the time the player was on screen. A screen the gates refuse, or a presence tick that
 * finds another app (or the shade, or a call) in front, tells the Segmenter the player left, which
 * pauses the open reel. Leaving for longer than the session gap ends the sitting where the reel was last
 * seen, never at the time of whatever screen comes next.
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
    private val identity = ReelIdentityTracker()
    private val sittingState = MutableStateFlow(false)
    private val generationCounter = AtomicLong(0)
    private var staleSessionsClosed = false
    private var lastForegroundPackage: String? = null
    private var eventCount = 0L
    private var deniedCount = 0L

    /** Whether the open reel's player is on screen, as far as the last screen or tick could tell. */
    private var playerOnScreen = false

    /** The package that last showed the player: the one a presence tick must find in front. */
    private var playerPackage: String? = null

    /**
     * The app whose last refused screen was a chat. A reel opened full-screen from a chat can show no
     * chat marker at all, so after a chat the player is refused until the user moves to another reel,
     * or until it shows the very reel that was open before the chat (the user came back to it). At
     * worst one reel is missed; a reel from a private chat is never captured.
     */
    private var chatTaintedPackage: String? = null

    /** True while a sitting is open. The service runs the presence tick only then. */
    val sittingOpen: StateFlow<Boolean> = sittingState.asStateFlow()

    /** The capture generation to stamp on new input. Safe to read from any thread. */
    val generation: Long get() = generationCounter.get()

    /** One queued input, in order: a harvested screen or a presence tick. */
    suspend fun accept(input: CaptureInput) {
        mutex.withLock {
            if (input.generation != generationCounter.get()) {
                // Harvested before a Stop or screen-off that has since been flushed: replaying it would
                // open a new sitting that only the next one closes, hours later.
                logger.d(TAG, "dropped input from an ended capture generation")
                return@withLock
            }
            when (input) {
                is CaptureInput.Snapshot -> processLocked(input.snapshot)
                is CaptureInput.PresenceTick -> presenceLocked(input.atMs, input.rootPackage)
            }
        }
    }

    /**
     * Force-close the open session (Stop, screen-off or disconnect) using the real current time. Flushes
     * the open reel's span through the Segmenter and marks the session ended, so the last reel is persisted
     * and no stale session is left open. It also starts a new capture generation, so anything harvested
     * before this moment and still queued is dropped rather than replayed into a new sitting.
     */
    suspend fun flush() {
        mutex.withLock {
            generationCounter.incrementAndGet()
            val ended = sessions.end() ?: return@withLock
            closeSession(ended, closeAtMs = clock.now().toEpochMilli())
            logger.i(TAG, "session force-closed (stop/screen-off) session=${ended.id.value}")
        }
    }

    /**
     * Close the sessions a process death left marked open, at their last saved reel's exit (or their
     * start when they saved none). Run on connect, before any input. If the vault cannot be opened yet,
     * it is tried again when the next sitting starts.
     */
    suspend fun recoverStaleSessions() {
        mutex.withLock { closeStaleSessionsLocked() }
    }

    private suspend fun closeStaleSessionsLocked() {
        if (staleSessionsClosed) return
        when (val result = sessionRepository.closeStale(keepOpen = sessions.current?.id)) {
            is AppResult.Success -> {
                staleSessionsClosed = true
                if (result.data > 0) logger.i(TAG, "closed ${result.data} session(s) left open by a process death")
            }
            is AppResult.Failure ->
                logger.w(TAG, "could not close stale sessions yet: ${result.error.description}", result.error.cause)
        }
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
            if (surface == Surface.DENIED_CHAT) chatTaintedPackage = snapshot.packageName
            reportDeniedSurface(surface)
            refused(snapshot.timestampMs)
            return
        }
        // Fail-closed gate 2 (SECONDARY): even on a player, a password/OTP/keyboard field ⇒ deny.
        if (SensitiveSurfaceGuard.isSensitive(snapshot)) {
            logger.d(TAG, "gate ${snapshot.packageName} -> REEL_PLAYER but SENSITIVE field ⇒ denied")
            refused(snapshot.timestampMs)
            return
        }
        // Gate 3: the player straight after a chat may be the chat's reel. A move to another reel lifts
        // this (that move's own reading, taken mid-swipe, is refused with the rest), and so does the
        // reel that was open before the chat coming back.
        if (chatTaintedPackage == snapshot.packageName && !leavesChat(snapshot)) {
            logger.d(TAG, "gate ${snapshot.packageName} -> REEL_PLAYER right after a chat ⇒ denied")
            refused(snapshot.timestampMs)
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
        // The previous sitting ended at its own last sign of life, not at this snapshot's time.
        tick.previousEnded?.let { ended -> closeSession(ended, closeAtMs = ended.lastEventAtMs) }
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
            sittingState.value = true
            closeStaleSessionsLocked()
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
            playerLeft(tick.session, snapshot.timestampMs)
            return
        }

        // Which reel this is comes from pager moves and creator changes, not from the longest text on
        // screen; the tracker also holds the caption fixed against anything drawn over the player.
        val identified = identity.identify(observation, snapshot.eventType, snapshot.pagerIndex)
        val events = bridge.toEvents(identified, snapshot.eventType)
        if (events.any { it is RawEvent.PlayerSeen }) {
            playerOnScreen = true
            playerPackage = snapshot.packageName
        }
        events.forEach { raw ->
            segmenter.onEvent(tick.session.id, raw)?.let {
                logger.i(TAG, "span closed ⇒ ingest (session=${tick.session.id.value})")
                ingest(it)
            }
        }

        maybeHeartbeat(snapshot.sourceApp.name)
    }

    /** Whether [snapshot], the first player after a chat, ends the chat's hold on the player. */
    private fun leavesChat(snapshot: CaptureSnapshot): Boolean {
        if (identity.isPagerMove(snapshot.eventType, snapshot.pagerIndex)) {
            chatTaintedPackage = null
            return false
        }
        val back = registry.adapterFor(snapshot.sourceApp)?.observe(snapshot)?.let(identity::showsOpenReel) == true
        if (back) chatTaintedPackage = null
        return back
    }

    /**
     * A presence tick. The app that showed the player still in front keeps a present reel's clock
     * running and the sitting alive; anything else in front, or no readable window, means the player left.
     */
    private suspend fun presenceLocked(
        atMs: Long,
        rootPackage: String?,
    ) {
        val session = sessions.current ?: return
        if (rootPackage != null && rootPackage == playerPackage) {
            if (playerOnScreen) {
                sessions.touch(atMs)
                segmenter
                    .onEvent(session.id, RawEvent.PlayerInFront(Instant.ofEpochMilli(atMs), session.sourceApp))
                    ?.let { ingest(it) }
            }
        } else {
            playerLeft(session, atMs)
        }
        endSessionIfIdle(atMs)
    }

    /** A screen the gates refused: if the player was on screen, it has left. */
    private suspend fun refused(atMs: Long) {
        val session = sessions.current ?: return
        playerLeft(session, atMs)
        endSessionIfIdle(atMs)
    }

    private suspend fun playerLeft(
        session: SessionTracker.Active,
        atMs: Long,
    ) {
        identity.playerLost()
        if (!playerOnScreen) return
        playerOnScreen = false
        segmenter
            .onEvent(session.id, RawEvent.PlayerLost(Instant.ofEpochMilli(atMs), session.sourceApp))
            ?.let { ingest(it) }
    }

    /** Away from the player for longer than the session gap: the sitting is over. */
    private suspend fun endSessionIfIdle(atMs: Long) {
        val ended = sessions.endIfIdle(atMs) ?: return
        closeSession(ended, closeAtMs = ended.lastEventAtMs)
        logger.i(TAG, "session ended after the player left (session=${ended.id.value})")
    }

    /**
     * Close [ended]'s open reel and mark the session over. A reel still on screen counts up to
     * [closeAtMs]; the session ends at the later of that reel's exit and its own last sign of life.
     */
    private suspend fun closeSession(
        ended: SessionTracker.Active,
        closeAtMs: Long,
    ) {
        val closed = segmenter.endSession(ended.id, Instant.ofEpochMilli(closeAtMs))
        closed?.let { ingest(it) }
        val endedAtMs = maxOf(ended.lastEventAtMs, closed?.exitAt?.toEpochMilli() ?: ended.lastEventAtMs)
        sessionRepository.end(ended.id, endedAtMs)
        identity.reset()
        playerOnScreen = false
        playerPackage = null
        sittingState.value = sessions.current != null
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
