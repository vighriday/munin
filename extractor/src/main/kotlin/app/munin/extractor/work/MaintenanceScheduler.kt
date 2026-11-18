package app.munin.extractor.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.munin.core.common.MuninLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Registers the periodic DB-hygiene [MaintenanceWorker]. Called once at app start; the
 * unique periodic work is KEEP-policied so repeated calls don't reset the schedule. Runs ~daily under
 * battery-not-low (no charging/idle requirement — purging a few rows is cheap, and we WANT it to run on
 * a device that rarely charges overnight, which is exactly where unbounded growth would otherwise bite).
 */
@Singleton
class MaintenanceScheduler
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val logger: MuninLogger,
    ) {
        fun schedule() {
            try {
                val request =
                    PeriodicWorkRequestBuilder<MaintenanceWorker>(1, TimeUnit.DAYS)
                        .setConstraints(
                            Constraints.Builder().setRequiresBatteryNotLow(true).build(),
                        )
                        .build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    UNIQUE_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request,
                )
            } catch (e: Exception) {
                logger.e(TAG, "failed to schedule maintenance worker", e)
            }
        }

        private companion object {
            const val TAG = "MaintenanceScheduler"
            const val UNIQUE_NAME = "munin.maintenance.daily"
        }
    }
