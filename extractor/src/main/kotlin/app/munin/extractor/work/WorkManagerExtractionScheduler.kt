package app.munin.extractor.work

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import app.munin.core.common.MuninLogger
import app.munin.recorder.ExtractionScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * WorkManager-backed [ExtractionScheduler]. Enqueues one deferred tier-2 [ExtractionWorker] per
 * captured item under [ExtractionWork.tier2Constraints] (battery not low), keyed
 * uniquely on the item id with [ExistingWorkPolicy.KEEP] so re-ingesting the same span never
 * double-schedules. Scheduling is best-effort: any failure is logged, never thrown, so it can't
 * disturb the capture path.
 */
@Singleton
class WorkManagerExtractionScheduler
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val logger: MuninLogger,
    ) : ExtractionScheduler {
        override fun schedule(itemId: String) {
            try {
                val request =
                    OneTimeWorkRequestBuilder<ExtractionWorker>()
                        .setConstraints(ExtractionWork.tier2Constraints())
                        .setInputData(Data.Builder().putString(ExtractionWork.KEY_CAPTURE_EVENT_ID, itemId).build())
                        .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "${ExtractionWork.TIER2_UNIQUE_PREFIX}:$itemId",
                    ExistingWorkPolicy.KEEP,
                    request,
                )
            } catch (e: Exception) {
                logger.e(TAG, "failed to schedule extraction for $itemId", e)
            }
        }

        /**
         * Runs one drain once the phone is on a charger and [delayMs] has passed, for the jobs that wait to
         * run Gemma. Keeps an already scheduled one, so repeated calls never stack drains.
         */
        fun scheduleWhenCharging(delayMs: Long) {
            try {
                val request =
                    OneTimeWorkRequestBuilder<ExtractionWorker>()
                        .setConstraints(ExtractionWork.gemmaConstraints())
                        .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                        .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    ExtractionWork.TIER2_CHARGING_WORK,
                    ExistingWorkPolicy.KEEP,
                    request,
                )
            } catch (e: Exception) {
                logger.e(TAG, "failed to schedule the charging drain", e)
            }
        }

        private companion object {
            const val TAG = "ExtractionScheduler"
        }
    }
