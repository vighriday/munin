package app.munin.recorder.service

import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.IBinder
import androidx.core.content.ContextCompat
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninLogger
import app.munin.core.datastore.SettingsDataStore
import app.munin.recorder.RecorderRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground service that hosts capture. It exists to keep capture running with a
 * persistent, user-visible notification (the honest capture indicator). The
 * passive text capture itself is driven by [MuninAccessibilityService]; this
 * service owns the foreground lifecycle + capture on/off state.
 *
 * Capture and its notification stand or fall together. If Android won't show the notification, capture
 * does not start, and if it gets blocked later, capture pauses.
 */
@AndroidEntryPoint
class CaptureService : Service() {
    @Inject lateinit var recorder: RecorderRepository

    @Inject lateinit var logger: MuninLogger

    @Inject lateinit var settings: SettingsDataStore

    @Inject lateinit var dispatchers: DispatcherProvider

    private val scope by lazy { CoroutineScope(SupervisorJob() + dispatchers.io) }

    /** True from a successful start until capture stops or pauses. */
    private var capturing = false

    /** Android announces when the user blocks Munin's notifications, which would hide the indicator. */
    private val indicatorReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) = onIndicatorStateChanged()
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this,
            indicatorReceiver,
            IntentFilter().apply {
                addAction(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED)
                addAction(NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onDestroy() {
        unregisterReceiver(indicatorReceiver)
        scope.cancel()
        super.onDestroy()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        // A null intent is the OS re-delivering a START_STICKY restart (no user action). Starting a
        // foreground service from the background on API 31+ throws ForegroundServiceStartNotAllowed,
        // so a restart never starts capture itself: the accessibility service brings it back when it
        // reconnects. A capture already running is left alone, and stopSelf(startId) cannot cancel a
        // real start that arrived in the meantime.
        if (intent == null) {
            if (capturing) return START_STICKY
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return when (intent.action) {
            ACTION_STOP -> {
                stop()
                START_NOT_STICKY
            }
            ACTION_REPOST_INDICATOR -> repostIndicator(startId)
            else -> if (start()) START_STICKY else START_NOT_STICKY
        }
    }

    /** Enter the foreground. Returns false (and stands down) if capture can't run visibly. */
    private fun start(): Boolean =
        try {
            // Entered even when about to refuse: a service begun with startForegroundService that
            // doesn't call startForeground within seconds crashes the app.
            startForeground(CaptureNotification.NOTIFICATION_ID, CaptureNotification.build(this))
            if (CaptureNotification.canShow(this)) {
                capturing = true
                CaptureNotification.cancelPaused(this)
                recorder.setUserCaptureEnabled(true)
                // Persist the intent so it survives process death. The accessibility service restores
                // it on reconnect, with the notification, so capture never runs silent.
                scope.launch { settings.setCaptureEnabled(true) }
                logger.i(TAG, "capture service started (foreground)")
                true
            } else {
                logger.w(TAG, "capture notification is blocked; capture not started")
                pause()
                false
            }
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException (API 31+), OEM FGS limits, or the ~5s
            // startForeground deadline — never crash the app. Reflect the honest OFF state instead.
            logger.e(TAG, "foreground start refused; capture not started", e)
            pause()
            false
        }

    /** Android 14 lets the user swipe the notification away. While capture runs, it comes straight back. */
    private fun repostIndicator(startId: Int): Int {
        if (!capturing) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return try {
            startForeground(CaptureNotification.NOTIFICATION_ID, CaptureNotification.build(this))
            START_STICKY
        } catch (e: Exception) {
            logger.e(TAG, "capture notification could not be shown again; pausing capture", e)
            pause()
            START_NOT_STICKY
        }
    }

    /** Android 15 calls this when a time-limited foreground service must end. Stop in time, or it crashes. */
    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        logger.w(TAG, "foreground time limit reached; pausing capture")
        pause()
    }

    /** Capture may not outlive its notification. */
    internal fun onIndicatorStateChanged() {
        if (!capturing || CaptureNotification.canShow(this)) return
        logger.w(TAG, "capture notification was blocked; pausing capture")
        pause()
    }

    /**
     * Capture stops now, but the user's choice to have it on is kept, so it returns at the next
     * reconnect or when they tap the "paused" notification.
     */
    private fun pause() {
        capturing = false
        recorder.setUserCaptureEnabled(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        CaptureNotification.postPaused(this)
        stopSelf()
    }

    private fun stop() {
        capturing = false
        // Clears the USER intent → isCapturing becomes false → the a11y consumer stops processing
        // even though the accessibility service stays bound. Stop now actually stops capture.
        recorder.setUserCaptureEnabled(false)
        scope.launch { settings.setCaptureEnabled(false) }
        CaptureNotification.cancelPaused(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        logger.i(TAG, "capture service stopped")
    }

    companion object {
        const val ACTION_STOP = "app.munin.recorder.action.STOP"
        internal const val ACTION_REPOST_INDICATOR = "app.munin.recorder.action.REPOST_INDICATOR"
        private const val TAG = "CaptureService"

        /**
         * Request the foreground capture service. Returns false if the platform refused the start, or
         * if Android would not show the capture notification.
         *
         * `startForegroundService` throws ForegroundServiceStartNotAllowedException **synchronously in
         * the caller** on API 31+ when invoked from a background context (e.g. a WorkManager-spawned
         * cold-start) — before the service's own onStartCommand try/catch can run. So the throw is
         * caught HERE; a refused start stands down instead of crashing the process. Callers
         * should still gate on foreground-eligibility (see MuninApplication) to avoid attempting it at all.
         */
        fun start(context: Context): Boolean {
            if (!CaptureNotification.canShow(context)) return false
            return try {
                context.startForegroundService(Intent(context, CaptureService::class.java))
                true
            } catch (e: Exception) {
                // ForegroundServiceStartNotAllowedException (API 31+) or OEM FGS restriction — fail
                // closed: capture simply doesn't resume until the user taps Start from the foreground.
                false
            }
        }

        /** Whether Android will show the capture notification, without which capture may not run. */
        fun canShowIndicator(context: Context): Boolean = CaptureNotification.canShow(context)

        fun stop(context: Context) {
            context.startService(
                Intent(context, CaptureService::class.java).setAction(ACTION_STOP),
            )
        }
    }
}
