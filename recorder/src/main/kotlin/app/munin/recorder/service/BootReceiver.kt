package app.munin.recorder.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.munin.core.common.DispatcherProvider
import app.munin.core.common.MuninLogger
import app.munin.core.datastore.SettingsDataStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Resumes capture across a device reboot (OEM resilience). On `BOOT_COMPLETED`, if the user had
 * capture enabled, restart the foreground [CaptureService] — which restores the honest "capture is
 * on" notification together with the capture intent, so capture never silently resumes. If capture
 * was off, this does nothing (fail-closed: a reboot never turns capture ON).
 *
 * The a11y service itself is re-enabled by the system if the user granted it; this receiver restores
 * Munin's foreground-service half so the two come back together.
 */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject lateinit var settings: SettingsDataStore

    @Inject lateinit var dispatchers: DispatcherProvider

    @Inject lateinit var logger: MuninLogger

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) {
            return
        }
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + dispatchers.io).launch {
            try {
                if (settings.captureEnabled.first()) {
                    logger.i(TAG, "boot: capture was enabled → restarting foreground service")
                    CaptureService.start(appContext)
                } else {
                    logger.i(TAG, "boot: capture was off → staying stopped (fail-closed)")
                }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "BootReceiver"
    }
}
