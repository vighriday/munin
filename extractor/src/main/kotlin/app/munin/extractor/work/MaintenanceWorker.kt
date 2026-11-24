package app.munin.extractor.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.common.getOrNull
import app.munin.core.crypto.VaultGate
import app.munin.core.datastore.SettingsDataStore
import app.munin.core.model.SensitivityLevel
import app.munin.extractor.classify.SensitivityClassifier
import app.munin.observability.TelemetryBus
import app.munin.observability.lifecycle
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.vault.ExcludedContentScrubber
import app.munin.vault.RetentionEngine
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first

/**
 * Periodic DB-hygiene worker. The audit trail (`audit_log`) and the ingestion queue
 * (`ingestion_job`) otherwise grow without bound — persistToAudit writes every telemetry event
 * forever, and terminal DONE/DEAD jobs were never purged — bloating the encrypted SQLCipher DB and
 * slowing hot-path scans on a budget phone over weeks of daily capture.
 *
 * This calls [RetentionEngine.purgeTransient], which deletes DONE/DEAD ingestion jobs and audit rows
 * older than the retention window. Scheduled by [MaintenanceScheduler] to run ~daily under light
 * constraints. Best-effort: a purge failure returns retry, never crashes.
 */
@HiltWorker
class MaintenanceWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val retention: RetentionEngine,
        private val settings: SettingsDataStore,
        private val logger: MuninLogger,
        private val telemetry: TelemetryBus,
        private val clock: MuninClock,
        private val vaultGate: VaultGate,
        private val scrubber: ExcludedContentScrubber,
        private val sensitivityClassifier: SensitivityClassifier,
    ) : CoroutineWorker(appContext, params) {
        override suspend fun doWork(): Result {
            // The vault's key needs an unlocked phone. WorkManager can start this process while the
            // phone is locked; touching the database then would fail, so wait for the next attempt.
            if (!vaultGate.isOpenable()) return Result.retry()
            val now = clock.now().toEpochMilli()
            val purged = retention.purgeTransient(now - RETENTION_WINDOW_MS).getOrNull()
            if (purged == null) {
                logger.w(TAG, "maintenance purge failed; will retry")
                return Result.retry()
            }

            // Older builds saved a reel's content before classifying it. Clear what they left behind.
            val scrubbed =
                scrubber.scrub { caption ->
                    sensitivityClassifier.classify(caption).level == SensitivityLevel.EXCLUDED
                }.getOrNull()
            if (scrubbed == null) {
                logger.w(TAG, "excluded-content scrub failed; will retry")
                return Result.retry()
            }

            val expired = applyRetentionPolicy(now)
            if (expired == null) {
                logger.w(TAG, "retention sweep failed; will retry")
                return Result.retry()
            }

            telemetry.lifecycle(
                component = ComponentType.WORKER,
                label = "maintenance",
                state = HealthState.HEALTHY,
                now = clock.now(),
                message =
                    "purged $purged transient rows older than ${RETENTION_WINDOW_DAYS}d; " +
                        "$expired records expired; $scrubbed excluded spans scrubbed",
                attributes =
                    mapOf(
                        "purged" to purged.toString(),
                        "expired" to expired.toString(),
                        "scrubbed" to scrubbed.toString(),
                    ),
            )
            logger.i(TAG, "maintenance complete: $purged transient, $expired expired, $scrubbed scrubbed")
            return Result.success()
        }

        /**
         * Delete memories older than the user's retention window, if they set one.
         *
         * Returns 0 when no policy is configured, which is the default and the overwhelmingly common
         * case — this must never delete a memory the user did not ask it to. `first()` reads the
         * setting once per run rather than observing it, so a policy the user turns off between runs
         * cannot still be in flight.
         *
         * The sweep is bounded per call, so this loops until a short batch comes back. The bound is
         * what keeps a first sweep over a years-old vault from holding one transaction open for
         * minutes on a budget phone; the loop is what stops that bound from turning into a policy
         * that never catches up.
         */
        private suspend fun applyRetentionPolicy(nowMs: Long): Int? {
            val days = settings.retentionDays.first() ?: return 0
            val cutoff = nowMs - days * MILLIS_PER_DAY
            var total = 0
            while (true) {
                val removed = retention.purgeCapturedBefore(cutoff).getOrNull() ?: return null
                total += removed
                if (removed < RetentionEngine.RETENTION_SWEEP_LIMIT) return total
                // A run that keeps finding full batches is a first sweep over a long backlog. Cap the
                // work per invocation; WorkManager will call again rather than run for minutes.
                if (total >= MAX_EXPIRED_PER_RUN) return total
            }
        }

        private companion object {
            const val TAG = "MaintenanceWorker"
            const val RETENTION_WINDOW_DAYS = 30L
            const val RETENTION_WINDOW_MS = RETENTION_WINDOW_DAYS * 24 * 60 * 60 * 1000L
            const val MILLIS_PER_DAY = 24L * 60 * 60 * 1000

            /** Ceiling on memories expired in one run, so a long backlog is drained over several. */
            const val MAX_EXPIRED_PER_RUN = 2_000
        }
    }
