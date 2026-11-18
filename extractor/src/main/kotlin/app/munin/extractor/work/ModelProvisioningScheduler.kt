package app.munin.extractor.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import app.munin.core.common.MuninLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Kicks off [ModelProvisioningWorker] once per launch. REPLACE (not KEEP) so a model bundled or staged
 * AFTER a prior successful run is still picked up on the next launch — provisioning is idempotent, so
 * re-running is cheap (a couple of file-existence checks) when there is no new work. Constraints keep it
 * off a low battery / nearly-full disk, since copying + hashing a large `.task` is heavy.
 */
@Singleton
class ModelProvisioningScheduler
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val logger: MuninLogger,
    ) {
        fun schedule() {
            try {
                val request =
                    OneTimeWorkRequestBuilder<ModelProvisioningWorker>()
                        .setConstraints(
                            Constraints.Builder()
                                .setRequiresStorageNotLow(true)
                                .setRequiresBatteryNotLow(true)
                                .build(),
                        )
                        .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    UNIQUE_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request,
                )
            } catch (e: Exception) {
                logger.e(TAG, "failed to schedule model provisioning", e)
            }
        }

        private companion object {
            const val TAG = "ModelProvisioningScheduler"
            const val UNIQUE_NAME = "munin.model.provisioning"
        }
    }
