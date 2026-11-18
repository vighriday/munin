package app.munin.recorder.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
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
 */
@AndroidEntryPoint
class CaptureService : Service() {
    @Inject lateinit var recorder: RecorderRepository

    @Inject lateinit var logger: MuninLogger

    @Inject lateinit var settings: SettingsDataStore

    @Inject lateinit var dispatchers: DispatcherProvider

    private val scope by lazy { CoroutineScope(SupervisorJob() + dispatchers.io) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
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
        // so don't attempt it here — quietly stand down and wait for an explicit user start.
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        return when (intent.action) {
            ACTION_STOP -> {
                stop()
                START_NOT_STICKY
            }
            else -> if (start()) START_STICKY else START_NOT_STICKY
        }
    }

    /** Enter the foreground. Returns false (and stands down) if the platform refuses the start. */
    private fun start(): Boolean =
        try {
            startForeground(CaptureNotification.NOTIFICATION_ID, CaptureNotification.build(this))
            recorder.setUserCaptureEnabled(true)
            // Persist the intent so it survives process death — restored (with the notification) at
            // app start only if it was on. Notification + intent stay coupled; capture never runs silent.
            scope.launch { settings.setCaptureEnabled(true) }
            logger.i(TAG, "capture service started (foreground)")
            true
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException (API 31+), OEM FGS limits, or the ~5s
            // startForeground deadline — never crash the app. Reflect the honest OFF state instead.
            logger.e(TAG, "foreground start refused; capture not started", e)
            recorder.setUserCaptureEnabled(false)
            stopSelf()
            false
        }

    private fun stop() {
        // Clears the USER intent → isCapturing becomes false → the a11y consumer stops processing
        // even though the accessibility service stays bound. Stop now actually stops capture.
        recorder.setUserCaptureEnabled(false)
        scope.launch { settings.setCaptureEnabled(false) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        logger.i(TAG, "capture service stopped")
    }

    companion object {
        const val ACTION_STOP = "app.munin.recorder.action.STOP"
        private const val TAG = "CaptureService"

        /**
         * Request the foreground capture service. Returns false if the platform refused the start.
         *
         * `startForegroundService` throws ForegroundServiceStartNotAllowedException **synchronously in
         * the caller** on API 31+ when invoked from a background context (e.g. a WorkManager-spawned
         * cold-start) — before the service's own onStartCommand try/catch can run. So the throw is
         * caught HERE; a refused start stands down instead of crashing the process. Callers
         * should still gate on foreground-eligibility (see MuninApplication) to avoid attempting it at all.
         */
        fun start(context: Context): Boolean =
            try {
                context.startForegroundService(Intent(context, CaptureService::class.java))
                true
            } catch (e: Exception) {
                // ForegroundServiceStartNotAllowedException (API 31+) or OEM FGS restriction — fail
                // closed: capture simply doesn't resume until the user taps Start from the foreground.
                false
            }

        fun stop(context: Context) {
            context.startService(
                Intent(context, CaptureService::class.java).setAction(ACTION_STOP),
            )
        }
    }
}
