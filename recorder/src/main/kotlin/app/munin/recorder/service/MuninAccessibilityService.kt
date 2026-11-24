package app.munin.recorder.service

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.model.SessionId
import app.munin.observability.DeviceInfo
import app.munin.observability.TelemetryBus
import app.munin.observability.action.ActionInventoryHolder
import app.munin.observability.action.NodeAction
import app.munin.observability.heartbeat
import app.munin.observability.lifecycle
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.observability.reportIdentity
import app.munin.recorder.A11yEventType
import app.munin.recorder.AdapterRegistry
import app.munin.recorder.CaptureAppPolicy
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeField
import app.munin.recorder.RecorderRepository
import app.munin.recorder.SourceAppResolver
import app.munin.recorder.Surface
import app.munin.recorder.SurfaceClassifier
import app.munin.recorder.action.ActionInventoryProbe
import app.munin.recorder.action.ProbedNode
import app.munin.recorder.diagnostic.DiagnosticController
import app.munin.recorder.diagnostic.DiagnosticDump
import app.munin.recorder.diagnostic.DiagnosticSink
import app.munin.recorder.diagnostic.RedactedNode
import app.munin.recorder.diagnostic.Redaction
import app.munin.recorder.internal.ObservationToRawEvent
import app.munin.recorder.internal.SensitiveSurfaceGuard
import app.munin.recorder.internal.SessionTracker
import app.munin.segmenter.Segmenter
import app.munin.vault.CaptureSession
import app.munin.vault.SessionRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import javax.inject.Inject

/**
 * The real passive-capture spine. Turns live
 * short-form scrolling into structured, encrypted Memory Objects — reading ONLY recognized
 * Reel/Short player surfaces (fail-closed privacy; adapters return null on feed/stories/DMs).
 *
 * Threading discipline: `onAccessibilityEvent` runs on the main thread, so it copies the node
 * tree into an immutable [CaptureSnapshot] and hands it to a bounded [Channel] (DROP_OLDEST) —
 * a fast, non-blocking harvest. A single-consumer coroutine drains the channel off the main
 * thread and does the real work (session tracking, sensitive-surface guard, adapter dispatch,
 * the observation→RawEvent bridge, the Segmenter, and the Vault handoff) with no locks.
 */
@AndroidEntryPoint
class MuninAccessibilityService : AccessibilityService() {
    @Inject lateinit var registry: AdapterRegistry

    @Inject lateinit var recorder: RecorderRepository

    @Inject lateinit var segmenter: Segmenter

    @Inject lateinit var spanPipeline: SpanPipeline

    @Inject lateinit var sessionRepository: SessionRepository

    @Inject lateinit var telemetry: TelemetryBus

    @Inject lateinit var clock: MuninClock

    @Inject lateinit var dispatchers: DispatcherProvider

    @Inject lateinit var logger: MuninLogger

    @Inject lateinit var diagnosticController: DiagnosticController

    @Inject lateinit var diagnosticSink: DiagnosticSink

    @Inject lateinit var actionInventory: ActionInventoryHolder

    @Inject lateinit var appPolicy: CaptureAppPolicy

    @Inject lateinit var settings: SettingsDataStore

    private val sessions = SessionTracker()
    private val bridge = ObservationToRawEvent()
    private var lastBoundaryKey: String? = null
    private var lastForegroundPackage: String? = null
    private var eventCount = 0L
    private var deniedCount = 0L
    private var lastHarvestAtMs = 0L

    /**
     * A fixed seed session id stamped on the snapshot by the MAIN thread. [SessionTracker] is touched
     * ONLY by the consumer coroutine (single-thread confinement — no data race); the consumer assigns
     * the real session id before the adapter/segmenter see it, so this seed is never persisted.
     */
    private val placeholderSessionId = SessionId.new()

    private lateinit var scope: CoroutineScope
    private val channel =
        Channel<CaptureSnapshot>(
            capacity = CHANNEL_CAPACITY,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /**
     * "Finalize the open session now" signal (Stop / screen-off). Drained by the SAME consumer that
     * owns [SessionTracker], so the force-close runs single-threaded with the per-snapshot pipeline —
     * no data race on session state. Conflated: coalescing bursts to one finalize is fine.
     *
     * CONFLATED already means "keep only the latest" (capacity 1, drop-oldest), and passing an explicit
     * `onBufferOverflow` alongside it throws IllegalArgumentException at construction — that crashed the
     * accessibility service on-device before this fix. CONFLATED alone gives the coalesce-bursts-to-one
     * behaviour that is wanted here.
     */
    private val finalizeSignal = Channel<Unit>(capacity = Channel.CONFLATED)

    override fun onServiceConnected() {
        super.onServiceConnected()
        // IO dispatcher: the per-snapshot pipeline is dominated by Room + SQLCipher writes (IO-bound);
        // the Segmenter's per-event CPU cost is small. Keeping storage off the CPU pool avoids
        // contending with the rest of the app during a scroll burst.
        scope = CoroutineScope(SupervisorJob() + dispatchers.io)
        // The engine is connected, but capture only flows once the user also enables it (single
        // source of truth). Granting accessibility alone no longer starts capture — Start must be tapped.
        recorder.setAccessibilityConnected(true)
        telemetry.lifecycle(ComponentType.ACCESSIBILITY_SERVICE, "a11y", HealthState.HEALTHY, clock.now(), "connected")
        // Emit device facts + grant state ONCE at connect, so the God View shows the real device /
        // Android / adapter rows immediately — not blank until the user happens to scroll a reel.
        reportDeviceIdentity()
        scope.launch { consume() }
        // Force-close the open session when capture stops: without this, tapping Stop
        // early-returns onAccessibilityEvent so the open reel's span is never flushed — the last reel is
        // silently lost, or (if the user resumes 40 min later) the stale session closes with the new
        // event's timestamp, recording a ~40-min "watch" for a seconds-long reel and corrupting the
        // attention score. We watch isCapturing for true→false and route a finalize signal through the
        // SAME consumer coroutine (single-thread SessionTracker access — no data race).
        scope.launch {
            var wasCapturing = recorder.isCapturing.value
            recorder.isCapturing.collect { capturing ->
                if (wasCapturing && !capturing) {
                    finalizeSignal.trySend(Unit)
                    // Drop the action inventory when the user stops capture. Keeping it would leave the
                    // God View describing controls from a session that has ended as though they were
                    // live, which is the same class of lie as a stale health light.
                    actionInventory.clear()
                }
                wasCapturing = capturing
            }
        }
        // Screen-off also ends the sitting (same rationale) — a reel left on screen at lock must be
        // flushed with the real current time, not reopened stale on next unlock.
        registerReceiver(screenOffReceiver, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF))
        scope.launch { resumeCaptureIfWanted() }
        logger.i(TAG, "accessibility capture connected")
    }

    /**
     * The system reconnects this service after a process death, when the in-memory capture state is
     * gone. If the user had capture on, bring it back with its notification, or say that it is paused.
     * It never resumes unseen.
     */
    private suspend fun resumeCaptureIfWanted() {
        val wanted =
            try {
                settings.captureEnabled.first()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.e(TAG, "could not read the capture setting; leaving capture off", e)
                false
            }
        when (CaptureResumePolicy.decide(wanted, CaptureService.canShowIndicator(this))) {
            CaptureResume.STAY_OFF -> Unit
            CaptureResume.RESUME ->
                if (!CaptureService.start(this)) {
                    logger.w(TAG, "capture restart refused; offering a resume")
                    CaptureNotification.postPaused(this)
                }
            CaptureResume.HOLD_WITHOUT_INDICATOR -> {
                logger.w(TAG, "capture was on but its notification is blocked; staying off")
                recorder.setUserCaptureEnabled(false)
            }
        }
    }

    /** Screen-off → flush the open session via the consumer. */
    private val screenOffReceiver =
        object : android.content.BroadcastReceiver() {
            override fun onReceive(
                context: android.content.Context?,
                intent: android.content.Intent?,
            ) {
                finalizeSignal.trySend(Unit)
            }
        }

    override fun onDestroy() {
        // Defensive: onUnbind isn't strictly guaranteed before teardown on every path. Never leave
        // the consumer + channel running or isCapturing stuck true.
        recorder.setAccessibilityConnected(false)
        actionInventory.clear()
        unregisterScreenOffQuietly()
        if (::scope.isInitialized) scope.cancel()
        super.onDestroy()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        recorder.setAccessibilityConnected(false)
        telemetry.lifecycle(
            ComponentType.ACCESSIBILITY_SERVICE,
            "a11y",
            HealthState.STOPPED,
            clock.now(),
            "disconnected",
        )
        actionInventory.clear()
        unregisterScreenOffQuietly()
        if (::scope.isInitialized) scope.cancel()
        return super.onUnbind(intent)
    }

    private fun unregisterScreenOffQuietly() {
        try {
            unregisterReceiver(screenOffReceiver)
        } catch (_: IllegalArgumentException) {
            // Not registered (e.g. onServiceConnected never ran) — ignore.
        }
    }

    /** MAIN THREAD: copy primitives, harvest the tree into a snapshot, trySend, return fast. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val packageName = event.packageName?.toString() ?: return
        val sourceApp = SourceAppResolver.fromPackage(packageName)
        // The allowlist and the user's per-app switch, before anything is walked: an app they turned
        // off is not read at all, not even for a session row or a control inventory.
        if (!CaptureEventGate.mayRead(sourceApp, appPolicy)) return

        // Diagnostic (debug-only, and only while explicitly armed): dump the REDACTED structure of
        // this window regardless of capture on/off or the gate verdict — so we can prove the real
        // view-ids on DM/story/feed too. Text is redacted at the walk; nothing readable is stored.
        if (diagnosticController.consumeSlot()) dumpDiagnostic(packageName)

        // Honor the user's Stop: when capture is disabled the engine stays bound (a11y can't be
        // toggled per-app) but we do NO work — no harvest, no snapshot. This is what makes Stop real.
        if (!recorder.isCapturing.value) return

        // Perf: TYPE_WINDOW_CONTENT_CHANGED fires many times/sec on a reel player (video progress,
        // like-count ticks) — none move a reel boundary, but each would trigger a full main-thread
        // tree walk (the "scrolling felt heavy" report). Throttle content-changed harvests; always
        // let SCROLLED / WINDOW_STATE_CHANGED through (those are actual boundaries).
        //
        // event.eventTime is SystemClock.uptimeMillis() (monotonic ms-since-boot) — CORRECT for this
        // relative throttle delta, but it is NOT an epoch value and must NEVER be persisted as one
        // the snapshot's absolute timestampMs below is stamped from the real clock.
        val monotonicMs = event.eventTime.takeIf { it > 0 } ?: android.os.SystemClock.uptimeMillis()
        val eventType = mapEventType(event.eventType)
        if (eventType == A11yEventType.WINDOW_CONTENT && monotonicMs - lastHarvestAtMs < HARVEST_THROTTLE_MS) return
        lastHarvestAtMs = monotonicMs

        // Harvest the WHOLE active-window tree, not just event.source's changed subtree: the surface
        // gate needs the full tree to see any chat/comment/story marker (a partial subtree could hide
        // a deny-marker) and the complete, consistent id set for stable identity. With no active window
        // there is nothing to read, and a window from another app is refused. `rootInActiveWindow` is a
        // node we OWN → recycle it (and every child) so we don't leak the a11y node pool.
        val activeRoot = rootInActiveWindow ?: return // fetched once (each read returns a fresh node)
        val harvested =
            try {
                val root = CaptureEventGate.rootToWalk(activeRoot, activeRoot.packageName, packageName) ?: return
                harvest(root)
            } finally {
                recycleQuietly(activeRoot)
            }
        val fields = harvested.fields
        if (fields.isEmpty()) return

        val snapshot =
            CaptureSnapshot(
                sourceApp = sourceApp,
                packageName = packageName,
                eventType = eventType,
                fields = fields,
                // Absolute wall-clock epoch: this value is persisted as session/span
                // start/end and fed to Instant.ofEpochMilli, so it MUST be real epoch time, never
                // event.eventTime (uptime-since-boot, which dated every memory to 1970 and broke Recall
                // date grouping + the Attention Mirror). The monotonic value above is only for throttling.
                timestampMs = clock.now().toEpochMilli(),
                // Seed only — the consumer (single owner of SessionTracker) assigns the real id.
                sessionId = placeholderSessionId,
                controls = harvested.controls,
            )
        channel.trySend(snapshot)
    }

    override fun onInterrupt() {
        logger.d(TAG, "accessibility interrupted")
    }

    /**
     * Serializes the per-snapshot pipeline AND the finalize-session path so both touch [SessionTracker]
     * one-at-a-time (it is not thread-safe). The snapshot loop and the finalize collector run on the
     * same scope but different coroutines, so a mutex is the single-writer guarantee.
     */
    private val sessionMutex = kotlinx.coroutines.sync.Mutex()

    /** OFF MAIN THREAD: drain the channel, one snapshot at a time; a mutex serializes with finalize. */
    private suspend fun consume() {
        // Drain finalize signals concurrently; the mutex keeps them serialized with snapshot processing.
        scope.launch {
            // The value is never read: this is a Channel<Unit> where the ARRIVAL is the message.
            // Left as a `for` rather than `consumeEach`, which would additionally cancel the channel.
            @Suppress("UnusedPrivateProperty")
            for (signal in finalizeSignal) {
                try {
                    sessionMutex.withLock { finalizeActiveSession() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e(TAG, "finalize session failed", e)
                }
            }
        }
        for (snapshot in channel) {
            try {
                sessionMutex.withLock { processSnapshot(snapshot) }
            } catch (e: CancellationException) {
                throw e // cooperative cancellation must propagate, not be swallowed
            } catch (e: Throwable) {
                // A bad snapshot (Room exception, malformed tree, adapter NPE) — OR an OutOfMemoryError
                // on the low-RAM devices this targets — must NOT kill the consumer; that would silently
                // freeze capture while isCapturing still reads true. Catch
                // Throwable (not just Exception) so an OOM inside a snapshot write is survived. Log it,
                // mark the component degraded so the God View tells the truth, and keep draining.
                logger.e(TAG, "snapshot processing failed; skipping", e)
                telemetry.lifecycle(
                    ComponentType.ACCESSIBILITY_SERVICE,
                    "a11y",
                    HealthState.DEGRADED,
                    clock.now(),
                    "processing error: ${e.javaClass.simpleName}",
                )
            }
        }
    }

    /**
     * Force-close the open session (Stop / screen-off) using the REAL current epoch time.
     * Flushes the open reel's span through the Segmenter and marks the session ended, so the last reel
     * is persisted and no stale session is left open to be closed later with a wrong (future) timestamp.
     * Runs under [sessionMutex] so it never races the snapshot pipeline on [SessionTracker].
     */
    private suspend fun finalizeActiveSession() {
        val ended = sessions.end() ?: return
        val nowMs = clock.now().toEpochMilli()
        segmenter.endSession(ended.id, Instant.ofEpochMilli(nowMs))?.let { ingestAndSchedule(it) }
        sessionRepository.end(ended.id, nowMs)
        lastBoundaryKey = null
        logger.i(TAG, "session force-closed (stop/screen-off) session=${ended.id.value}")
    }

    /** The per-snapshot pipeline: session → sensitive guard → adapter → bridge → Segmenter → Vault. */
    private suspend fun processSnapshot(snapshot: CaptureSnapshot) {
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
            segmenter.endSession(ended.id, Instant.ofEpochMilli(snapshot.timestampMs))?.let { ingestAndSchedule(it) }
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
                ingestAndSchedule(it)
            }
        }

        maybeHeartbeat(snapshot.sourceApp.name)
    }

    /**
     * Persist a closed reel to the Vault, run realtime extraction so a Memory Object actually
     * exists, then schedule the deferred ML upgrade. All three are best-effort and must not throw
     * (each collaborator swallows its own errors) so a single failure never stalls the consumer.
     */
    private suspend fun ingestAndSchedule(span: app.munin.core.model.WatchSpan) {
        spanPipeline.process(span)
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

    /** Both products of one traversal. See [harvest] for why they are collected together. */
    private class Harvest {
        val fields = mutableListOf<NodeField>()
        val controls = mutableListOf<ProbedNode>()
    }

    /**
     * Walk the visible node tree into immutable [NodeField]s and [ProbedNode]s (bounded for cost).
     * Every child node obtained from `getChild` is a pooled instance we OWN — recycle it in a
     * `finally` after recursing so the framework's finite AccessibilityNodeInfo pool isn't leaked on
     * the hottest path.
     *
     * Both are collected on the SAME pass on purpose. They filter differently — a field is recorded
     * when the node carries text a person could read, a control when it advertises an action, and an
     * icon button has the second without the first — but a second full traversal is exactly the cost
     * that produced the "scrolling felt heavy" report, so the two accumulators share one walk.
     */
    private fun harvest(
        node: AccessibilityNodeInfo?,
        depth: Int = 0,
        out: Harvest = Harvest(),
        parentControl: Int? = null,
    ): Harvest {
        if (node == null || depth > MAX_DEPTH || out.fields.size > MAX_NODES) return out
        val text = node.text?.toString()?.takeIf { it.isNotBlank() }
        val desc = node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
        val visible = node.isVisibleToUser
        // Record ONLY nodes the user can actually see. Instagram keeps every bottom-nav tab mounted in
        // the same window, so a raw harvest carries the offscreen DM inbox / feed / search chrome on
        // every reel frame — and the surface gate then denies the reel as chat. Filtering to visible
        // nodes makes the gate judge what's on screen. We still RECURSE into an invisible container (a
        // visible child can live under a container the framework marks invisible), we just don't record
        // the invisible node itself.
        if ((text != null || desc != null) && visible) {
            out.fields +=
                NodeField(
                    viewId = node.viewIdResourceName,
                    text = text,
                    contentDesc = desc,
                    className = node.className?.toString(),
                    visibleToUser = true,
                )
        }

        // Read-only action inventory: what this node ADVERTISES
        // it can do. Nothing is performed here or anywhere downstream — the result is plain data with
        // no handle back to a node.
        var childParent = parentControl
        if (visible && out.controls.size < MAX_CONTROLS) {
            actionsOf(node)?.let { actions ->
                childParent = out.controls.size
                out.controls +=
                    ProbedNode(
                        viewId = node.viewIdResourceName,
                        className = node.className?.toString(),
                        label = text ?: desc,
                        depth = depth,
                        actions = actions,
                        parentIndex = parentControl,
                        visibleToUser = true,
                        enabled = node.isEnabled,
                    )
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                harvest(child, depth + 1, out, childParent)
            } finally {
                recycleQuietly(child)
            }
        }
        return out
    }

    /**
     * Which reportable actions this node advertises, or null when it advertises none.
     *
     * The cheap boolean flags act as a pre-filter before touching `actionList`, which allocates a list
     * per node. On a reel player a handful of nodes out of a couple of hundred are interactive, so the
     * added work stays proportional to the controls rather than to the tree. `actionList` is then the
     * authority on WHICH actions, because `isScrollable` alone cannot say whether a list can still
     * scroll backwards — and a panel claiming it could would be the kind of small lie this surface
     * exists to avoid.
     */
    private fun actionsOf(node: AccessibilityNodeInfo): Set<NodeAction>? {
        val interactive = node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable
        if (!interactive) return null
        val actions = mutableSetOf<NodeAction>()
        node.actionList.forEach { action -> REPORTED_ACTIONS[action.id]?.let(actions::add) }
        return actions.takeIf { it.isNotEmpty() }
    }

    /** Build + persist a redacted diagnostic dump of the current active window (debug/armed only).
     *  The real fields are used ONLY to compute the gate verdict and are discarded; only the redacted
     *  (text-free) structure is written. */
    private fun dumpDiagnostic(packageName: String) {
        val activeRoot = rootInActiveWindow ?: return
        val redacted = mutableListOf<RedactedNode>()
        val fields = mutableListOf<NodeField>()
        try {
            val root = CaptureEventGate.rootToWalk(activeRoot, activeRoot.packageName, packageName) ?: return
            diagnosticWalk(root, fields = fields, redacted = redacted)
        } finally {
            recycleQuietly(activeRoot)
        }
        val verdict = SurfaceClassifier.classify(fields).name
        val dump =
            DiagnosticDump(
                capturedAtMs = clock.now().toEpochMilli(),
                packageName = packageName,
                surfaceVerdict = verdict,
                nodeCount = redacted.size,
                nodes = redacted,
            )
        if (::scope.isInitialized) scope.launch { diagnosticSink.write(dump) }
    }

    /** One walk producing BOTH the transient real fields (for the verdict) and the persisted redacted
     *  nodes (text hashed). Records every node — even text-less containers — so container ids are proven. */
    private fun diagnosticWalk(
        node: AccessibilityNodeInfo?,
        depth: Int = 0,
        childIndex: Int = 0,
        fields: MutableList<NodeField>,
        redacted: MutableList<RedactedNode>,
    ) {
        if (node == null || depth > MAX_DEPTH || redacted.size > MAX_DIAGNOSTIC_NODES) return
        val text = node.text?.toString()?.takeIf { it.isNotBlank() }
        val desc = node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
        val viewId = node.viewIdResourceName
        val className = node.className?.toString()
        if (text != null || desc != null) fields += NodeField(viewId, text, desc, className)
        redacted += Redaction.node(viewId, className, depth, childIndex, text, desc, node.isVisibleToUser)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                diagnosticWalk(child, depth + 1, i, fields, redacted)
            } finally {
                recycleQuietly(child)
            }
        }
    }

    /** Recycle a node we obtained; a no-op on API 33+ but correct and harmless. */
    private fun recycleQuietly(node: AccessibilityNodeInfo) {
        try {
            @Suppress("DEPRECATION")
            node.recycle()
        } catch (_: IllegalStateException) {
            // Already recycled by the framework — ignore.
        }
    }

    /** Emit device facts + the accessibility grant once, so the God View identity card is populated
     *  from the moment the service connects (not blank until a reel scroll). PII-safe: ANDROID_ID is
     *  install/factory-scoped. */
    private fun reportDeviceIdentity() {
        val androidId =
            try {
                Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
            } catch (_: Exception) {
                null
            }
        telemetry.reportIdentity(
            DeviceInfo(
                deviceId = androidId,
                deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                androidRelease = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
                grants = mapOf("accessibility" to true),
            ),
            clock.now(),
        )
    }

    private fun mapEventType(type: Int): A11yEventType =
        when (type) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> A11yEventType.SCROLLED
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> A11yEventType.WINDOW_CONTENT
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> A11yEventType.WINDOW_STATE
            else -> A11yEventType.OTHER
        }

    private companion object {
        const val TAG = "MuninA11y"
        const val MAX_DEPTH = 40
        const val MAX_NODES = 600

        /**
         * Ceiling on controls reported per walk. A reel player exposes a handful; a number far above
         * that means the walk wandered somewhere it should not have, and the bound keeps the panel
         * readable either way.
         */
        const val MAX_CONTROLS = 64

        /**
         * Framework action ids worth reporting. A deliberate allowlist: the framework exposes dozens,
         * mostly focus and text-traversal plumbing that says nothing about what a person could do to a
         * reel, and listing them all would bury the three that matter.
         */
        val REPORTED_ACTIONS: Map<Int, NodeAction> =
            mapOf(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK.id to NodeAction.CLICK,
                AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK.id to NodeAction.LONG_CLICK,
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT.id to NodeAction.SET_TEXT,
                AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND.id to NodeAction.EXPAND,
                AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE.id to NodeAction.COLLAPSE,
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id to NodeAction.SCROLL_FORWARD,
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id to NodeAction.SCROLL_BACKWARD,
            )
        const val MAX_DIAGNOSTIC_NODES = 2_000 // diagnostics want the whole structure, not just text nodes
        const val CHANNEL_CAPACITY = 64
        const val HEARTBEAT_EVERY = 25L
        const val HARVEST_THROTTLE_MS = 300L
    }
}
