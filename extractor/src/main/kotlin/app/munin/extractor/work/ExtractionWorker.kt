package app.munin.extractor.work

import android.content.Context
import android.os.BatteryManager
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninLogger
import app.munin.core.common.isFailure
import app.munin.core.crypto.VaultGate
import app.munin.extractor.tier2.Tier2Upgrader
import app.munin.observability.ComputeGate
import app.munin.observability.ComputeVerdict
import app.munin.observability.TelemetryBus
import app.munin.observability.lifecycle
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.vault.IngestionQueue
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * The Tier-2 (deferred) extraction worker. It runs under [ExtractionWork.tier2Constraints] (battery not
 * low), or under [ExtractionWork.gemmaConstraints] when it was scheduled for Gemma work, and drains the
 * durable [IngestionQueue]: claiming due jobs, running [Tier2Upgrader] on each, and marking them complete,
 * failed or deferred, so the crash-safe checkpoint is real.
 *
 * Every AI task goes through hybrid inference. In the background Gemini Nano can't run, so the router
 * picks Gemma, the cloud (public text only) or defers. A job that must wait for the foreground, or for a
 * charger before Gemma runs, is deferred without counting an attempt, and a charging drain is scheduled.
 */
@HiltWorker
class ExtractionWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val queue: IngestionQueue,
        private val upgrader: Tier2Upgrader,
        private val scheduler: WorkManagerExtractionScheduler,
        private val logger: MuninLogger,
        private val telemetry: TelemetryBus,
        private val clock: MuninClock,
        private val computeGate: ComputeGate,
        private val vaultGate: VaultGate,
    ) : CoroutineWorker(appContext, params) {
        override suspend fun doWork(): Result {
            // The vault's key needs an unlocked phone. WorkManager can start this process while the
            // phone is locked; touching the database then would fail, so wait for the next attempt.
            if (!vaultGate.isOpenable()) return Result.retry()
            // Thermal / battery envelope, enforced: deferring loses nothing, because the queue is durable
            // and WorkManager retries with backoff.
            val verdict = computeGate.evaluate(clock.now().toEpochMilli())
            if (verdict != ComputeVerdict.ALLOWED) {
                telemetry.lifecycle(
                    component = ComponentType.WORKER,
                    label = "tier2-extraction",
                    state = HealthState.DEGRADED,
                    now = clock.now(),
                    message = "deferred: ${verdict.name}",
                )
                logger.i(TAG, "deferring tier-2 drain: $verdict")
                return Result.retry()
            }

            telemetry.lifecycle(
                component = ComponentType.WORKER,
                label = "tier2-extraction",
                state = HealthState.HEALTHY,
                now = clock.now(),
                message = "draining ingestion queue",
            )
            val drain = drain(charging = isCharging()) ?: return Result.retry()
            if (drain.waitingForCharger) scheduler.scheduleWhenCharging(CHARGING_DEFER_MS)

            telemetry.lifecycle(
                component = ComponentType.WORKER,
                label = "tier2-extraction",
                state = if (drain.writeFailed) HealthState.DEGRADED else HealthState.HEALTHY,
                now = clock.now(),
                message =
                    "drain done: processed=${drain.processed} failed=${drain.failed} " +
                        "deferred=${drain.deferred} writeFailed=${drain.writeFailed}",
                attributes =
                    mapOf(
                        "processed" to drain.processed.toString(),
                        "failed" to drain.failed.toString(),
                        "deferred" to drain.deferred.toString(),
                    ),
            )
            logger.i(TAG, "tier-2 drain complete: $drain")
            // A failed terminal write left a job stranded RUNNING — retry so it's recovered.
            return if (drain.writeFailed) Result.retry() else Result.success()
        }

        private data class Drain(
            var processed: Int = 0,
            var failed: Int = 0,
            var deferred: Int = 0,
            var writeFailed: Boolean = false,
            var waitingForCharger: Boolean = false,
        )

        /**
         * Drains in bounded batches: until the queue runs dry, a per-run job cap, or WorkManager stops the
         * worker. Null when the worker was stopped, so the caller returns retry and the reaper reclaims any
         * job left RUNNING. A deferred job is due again only later, so a run never claims it twice.
         */
        private suspend fun drain(charging: Boolean): Drain? {
            val drain = Drain()
            while (drain.processed + drain.failed + drain.deferred < MAX_JOBS_PER_RUN) {
                if (isStopped) return null
                val batch = queue.claim(clock.now().toEpochMilli())
                if (batch.isEmpty()) break
                for (job in batch) {
                    if (isStopped) return null
                    val spanId = job.watchSpanId
                    if (spanId == null) {
                        if (queue.complete(job.id).isFailure) drain.writeFailed = true
                        continue
                    }
                    record(drain, job.id, upgrader.upgrade(spanId, charging))
                }
            }
            return drain
        }

        private suspend fun record(
            drain: Drain,
            jobId: String,
            outcome: Tier2Upgrader.Outcome,
        ) {
            val now = clock.now().toEpochMilli()
            val written =
                when (outcome) {
                    Tier2Upgrader.Outcome.UPGRADED,
                    Tier2Upgrader.Outcome.ALREADY_UPGRADED,
                    Tier2Upgrader.Outcome.NO_TEXT,
                    Tier2Upgrader.Outcome.UNGROUNDED, // non-retryable: won't ground on a re-run
                    Tier2Upgrader.Outcome.EXCLUDED_PURGED, // fail-closed purge succeeded
                    -> {
                        drain.processed++
                        queue.complete(jobId)
                    }
                    Tier2Upgrader.Outcome.DEFERRED -> {
                        drain.deferred++
                        queue.defer(jobId, now, until = now + FOREGROUND_DEFER_MS)
                    }
                    Tier2Upgrader.Outcome.WAITING_FOR_CHARGING -> {
                        drain.deferred++
                        drain.waitingForCharger = true
                        queue.defer(jobId, now, until = now + CHARGING_DEFER_MS)
                    }
                    // The span is saved before its memory is linked, so a job claimed in between finds
                    // no memory yet. Retry with backoff; a span that never gets one is dead-lettered.
                    Tier2Upgrader.Outcome.NO_MEMORY,
                    Tier2Upgrader.Outcome.ERROR,
                    -> {
                        drain.failed++
                        queue.fail(jobId, outcome.name, now)
                    }
                }
            // A failed terminal write leaves the job RUNNING: flag it so the run returns retry and the
            // reaper plus a re-run recover it, instead of falsely reporting success.
            if (written.isFailure) drain.writeFailed = true
        }

        private fun isCharging(): Boolean =
            applicationContext.getSystemService(BatteryManager::class.java)?.isCharging == true

        private companion object {
            const val TAG = "ExtractionWorker"

            /** Per-run job cap, so one invocation never spins past its WorkManager window. */
            const val MAX_JOBS_PER_RUN = 500

            /** A job waiting for the foreground is due again in the background after this long. */
            const val FOREGROUND_DEFER_MS = 60 * 60 * 1000L

            /** A job waiting for a charger is due again, and the charging drain may start, after this long. */
            const val CHARGING_DEFER_MS = 15 * 60 * 1000L
        }
    }
