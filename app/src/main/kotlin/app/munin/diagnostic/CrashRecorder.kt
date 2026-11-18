package app.munin.diagnostic

import android.content.Context
import app.munin.core.common.MuninClock
import app.munin.observability.diagnostics.CrashLog
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Installs the process-wide uncaught-exception handler that writes to the on-device [CrashLog]
 * Munin has no network permission, so this local log is the only way a field crash
 * can ever be seen.
 *
 * **Chains to the previous handler.** The default handler is what actually terminates the process and
 * shows the system's "app has stopped" dialog; swallowing it would leave the app wedged in an undefined
 * state after a fatal error. We record, then delegate.
 */
@Singleton
class CrashRecorder
    @Inject
    constructor(
        @ApplicationContext context: Context,
        private val clock: MuninClock,
    ) {
        val crashLog: CrashLog = CrashLog(java.io.File(context.filesDir, "diagnostics/crash.log"))

        fun install() {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                // Recording is best-effort and never throws (CrashLog swallows its own failures), so a
                // logging problem can never replace the real crash with a different one.
                crashLog.record(throwable, thread.name, clock.now())
                previous?.uncaughtException(thread, throwable)
            }
        }
    }
