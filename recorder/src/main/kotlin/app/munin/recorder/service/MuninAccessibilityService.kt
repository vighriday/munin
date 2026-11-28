package app.munin.recorder.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import app.munin.observability.lifecycle
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.observability.reportIdentity
import app.munin.recorder.A11yEventType
import app.munin.recorder.CaptureAppPolicy
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.NodeBounds
import app.munin.recorder.NodeField
import app.munin.recorder.RecorderRepository
import app.munin.recorder.SourceAppResolver
import app.munin.recorder.SurfaceClassifier
import app.munin.recorder.action.ProbedNode
import app.munin.recorder.diagnostic.DiagnosticController
import app.munin.recorder.diagnostic.DiagnosticDump
import app.munin.recorder.diagnostic.DiagnosticSink
import app.munin.recorder.diagnostic.RedactedNode
import app.munin.recorder.diagnostic.Redaction
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The real passive-capture spine. Turns live
 * short-form scrolling into structured, encrypted Memory Objects — reading ONLY recognized
 * Reel/Short player surfaces (fail-closed privacy; adapters return null on feed/stories/DMs).
 *
 * Threading discipline: `onAccessibilityEvent` runs on the main thread, so it copies the node
 * tree into an immutable [CaptureSnapshot] and hands it to a bounded [Channel] (DROP_OLDEST) —
 * a fast, non-blocking harvest. While a sitting is open, a presence tick on the main thread also
 * queues the package of the window in front every [PRESENCE_TICK_MS], so time spent in another app is
 * never counted as watching. A single-consumer coroutine drains the channel off the main thread and
 * hands each input to [CapturePipeline], which does the real work (session tracking, the gates, adapter
 * dispatch, the observation→RawEvent bridge, the Segmenter, and the Vault handoff).
 */
@AndroidEntryPoint
class MuninAccessibilityService : AccessibilityService() {
    @Inject lateinit var recorder: RecorderRepository

    @Inject lateinit var pipeline: CapturePipeline

    @Inject lateinit var telemetry: TelemetryBus

    @Inject lateinit var clock: MuninClock

    @Inject lateinit var dispatchers: DispatcherProvider

    @Inject lateinit var logger: MuninLogger

    @Inject lateinit var diagnosticController: DiagnosticController

    @Inject lateinit var diagnosticSink: DiagnosticSink

    @Inject lateinit var actionInventory: ActionInventoryHolder

    @Inject lateinit var appPolicy: CaptureAppPolicy

    @Inject lateinit var settings: SettingsDataStore

    private val throttle = HarvestThrottle()
    private val mainHandler = Handler(Looper.getMainLooper())

    /** The app whose dropped content change the trailing harvest reads again. Main thread only. */
    private var trailingPackage: String? = null

    private val trailingHarvest =
        Runnable {
            val packageName = trailingPackage ?: return@Runnable
            if (throttle.trailingFired(SystemClock.uptimeMillis())) {
                harvestAndQueue(packageName, A11yEventType.WINDOW_CONTENT)
            }
        }

    /**
     * A fixed seed session id stamped on the snapshot by the MAIN thread. Sessions are owned ONLY by
     * [CapturePipeline] on the consumer coroutine; it assigns the real session id before the adapter or
     * the segmenter see the snapshot, so this seed is never persisted.
     */
    private val placeholderSessionId = SessionId.new()

    private lateinit var scope: CoroutineScope
    private val channel =
        Channel<CaptureInput>(
            capacity = CHANNEL_CAPACITY,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /**
     * "Finalize the open session now" signal (Stop / screen-off). [CapturePipeline] serializes the
     * force-close with the per-snapshot work, so there is no data race on session state. Conflated:
     * coalescing bursts to one finalize is fine.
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
        // A process death leaves the sitting it interrupted open. Close such sessions at their last reel
        // before taking any new input, so none shows as in progress forever.
        scope.launch {
            pipeline.recoverStaleSessions()
            consume()
        }
        // While a sitting is open, check every couple of seconds which app holds the screen, so time in
        // another app, the notification shade or a call is never counted as watching. Main thread, like
        // every other read of the window.
        scope.launch(dispatchers.main) {
            pipeline.sittingOpen.collectLatest { open -> if (open) tickWhileOpen() }
        }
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
        stopConsumerAndFlush()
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
        stopConsumerAndFlush()
        return super.onUnbind(intent)
    }

    /**
     * Stop the consumer, then save what it held: the open reel and its session are flushed on a scope of
     * their own, because the service scope is cancelled here. Without this a disconnect lost the last reel
     * and left its session open. Safe to run twice; the second flush finds nothing open.
     */
    private fun stopConsumerAndFlush() {
        mainHandler.removeCallbacks(trailingHarvest)
        if (!::scope.isInitialized) return
        scope.cancel()
        CoroutineScope(dispatchers.io).launch {
            try {
                pipeline.flush()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.e(TAG, "final flush on disconnect failed", e)
            }
        }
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
        // like-count ticks), and each would trigger a full main-thread tree walk (the "scrolling felt
        // heavy" report). Throttle content-changed harvests; always let SCROLLED / WINDOW_STATE_CHANGED
        // through. A dropped event schedules one trailing harvest, so the screen a burst settles on is
        // still read when no further event arrives. Uptime is only for this delta; the snapshot's
        // persisted timestampMs is stamped from the real clock.
        val eventType = mapEventType(event.eventType)
        if (!throttle.admit(eventType, SystemClock.uptimeMillis())) {
            scheduleTrailingHarvest(packageName)
            return
        }
        val pagerIndex = if (eventType == A11yEventType.SCROLLED) settledPage(event) else null
        harvestAndQueue(packageName, eventType, pagerIndex)
    }

    /**
     * MAIN THREAD: the page a reel pager settled on, read from a scroll event's item range. The source
     * node is fetched only for its height, which tells the full-screen pager from a list in a sheet.
     */
    private fun settledPage(event: AccessibilityEvent): Int? {
        if (event.fromIndex < 0 || event.fromIndex != event.toIndex) return null
        val source = event.source ?: return null
        val bounds = Rect()
        try {
            source.getBoundsInScreen(bounds)
        } finally {
            recycleQuietly(source)
        }
        return PagerSignal.settledPage(
            fromIndex = event.fromIndex,
            toIndex = event.toIndex,
            itemCount = event.itemCount,
            sourceHeightPx = bounds.height(),
            screenHeightPx = resources.displayMetrics.heightPixels,
        )
    }

    /** MAIN THREAD: after a dropped content change, read the settled screen once [HarvestThrottle] says so. */
    private fun scheduleTrailingHarvest(packageName: String) {
        val dueMs = throttle.trailingDueMs ?: return
        trailingPackage = packageName
        mainHandler.removeCallbacks(trailingHarvest)
        mainHandler.postAtTime(trailingHarvest, dueMs)
    }

    /** MAIN THREAD: harvest the active window of [packageName] into a snapshot and queue it. */
    private fun harvestAndQueue(
        packageName: String,
        eventType: A11yEventType,
        pagerIndex: Int? = null,
    ) {
        // A trailing harvest runs after its event, so the capture switch and the per-app switch are
        // checked again here: the user may have stopped capture or turned this app off since.
        val sourceApp = SourceAppResolver.fromPackage(packageName)
        if (!recorder.isCapturing.value || !CaptureEventGate.mayRead(sourceApp, appPolicy)) return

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
            } catch (e: Exception) {
                // A node can change or vanish mid-walk. A failed walk is a refused screen, never a crash
                // that ends capture.
                logger.w(TAG, "tree walk failed; screen refused", e)
                null
            } finally {
                recycleQuietly(activeRoot)
            }
        // A walk that failed or was cut short may have stopped before a deny marker. It is queued with
        // nothing read, which the gate refuses, so the open reel pauses instead of being read past it.
        val whole = harvested?.takeUnless { it.budget.cutShort }
        val fields = whole?.fields.orEmpty()
        if (whole != null && fields.isEmpty()) return

        val snapshot =
            CaptureSnapshot(
                sourceApp = sourceApp,
                packageName = packageName,
                eventType = eventType,
                fields = fields,
                // Absolute wall-clock epoch: this value is persisted as session/span
                // start/end and fed to Instant.ofEpochMilli, so it MUST be real epoch time, never
                // event.eventTime (uptime-since-boot, which dated every memory to 1970 and broke Recall
                // date grouping + the Attention Mirror). Uptime is only ever used for throttling.
                timestampMs = clock.now().toEpochMilli(),
                // Seed only — the consumer (single owner of SessionTracker) assigns the real id.
                sessionId = placeholderSessionId,
                pagerIndex = pagerIndex,
                controls = whole?.controls.orEmpty(),
            )
        channel.trySend(CaptureInput.Snapshot(snapshot, pipeline.generation))
    }

    override fun onInterrupt() {
        logger.d(TAG, "accessibility interrupted")
    }

    /** MAIN THREAD, while a sitting is open: queue a presence tick every [PRESENCE_TICK_MS]. */
    private suspend fun tickWhileOpen() {
        while (true) {
            delay(PRESENCE_TICK_MS)
            if (recorder.isCapturing.value) {
                val tick =
                    CaptureInput.PresenceTick(
                        clock.now().toEpochMilli(),
                        foregroundPackage(),
                        pipeline.generation,
                    )
                channel.trySend(tick)
            }
        }
    }

    /** The package of the window in front, read without walking it; null when no window can be read. */
    private fun foregroundPackage(): String? {
        val root = rootInActiveWindow ?: return null
        return try {
            root.packageName?.toString()
        } finally {
            recycleQuietly(root)
        }
    }

    /**
     * OFF MAIN THREAD: drain the channel, one input at a time. [CapturePipeline] serializes each input
     * with the finalize path, so the two never touch session state at once.
     */
    private suspend fun consume() {
        // Drain finalize signals concurrently; the pipeline's lock keeps them serialized with snapshots.
        scope.launch {
            // The value is never read: this is a Channel<Unit> where the ARRIVAL is the message.
            // Left as a `for` rather than `consumeEach`, which would additionally cancel the channel.
            @Suppress("UnusedPrivateProperty")
            for (signal in finalizeSignal) {
                try {
                    pipeline.flush()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.e(TAG, "finalize session failed", e)
                }
            }
        }
        for (input in channel) {
            try {
                pipeline.accept(input)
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

    /** Both products of one traversal. See [harvest] for why they are collected together. */
    private class Harvest {
        val fields = mutableListOf<NodeField>()
        val controls = mutableListOf<ProbedNode>()

        /** Reused for every node's bounds on one walk. */
        val rect = Rect()

        /** Bounds the walk; a walk cut short is refused, not read. */
        val budget = WalkBudget()
    }

    /** The node's visible on-screen rectangle, which tells two reels apart while a swipe is held. */
    private fun boundsOf(
        node: AccessibilityNodeInfo,
        rect: Rect,
    ): NodeBounds {
        node.getBoundsInScreen(rect)
        return NodeBounds(rect.left, rect.top, rect.right, rect.bottom)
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
        if (node == null || depth > MAX_DEPTH) return out
        if (out.budget.cutShort || !out.budget.visit()) return out
        val text = node.text?.toString()?.takeIf { it.isNotBlank() }
        val desc = node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
        val visible = node.isVisibleToUser
        // Record ONLY nodes the user can actually see. Instagram keeps every bottom-nav tab mounted in
        // the same window, so a raw harvest carries the offscreen DM inbox / feed / search chrome on
        // every reel frame — and the surface gate then denies the reel as chat. Filtering to visible
        // nodes makes the gate judge what's on screen. We still RECURSE into an invisible container (a
        // visible child can live under a container the framework marks invisible), we just don't record
        // the invisible node itself.
        val hasLabel = text != null || desc != null
        if (hasLabel && visible && out.budget.mayRecord(out.fields.size)) {
            out.fields +=
                NodeField(
                    viewId = node.viewIdResourceName,
                    text = text,
                    contentDesc = desc,
                    className = node.className?.toString(),
                    visibleToUser = true,
                    showingHint = node.isShowingHintText,
                    bounds = boundsOf(node, out.rect),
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

        /** How often an open sitting checks which app holds the screen. */
        const val PRESENCE_TICK_MS = 2_000L
    }
}
