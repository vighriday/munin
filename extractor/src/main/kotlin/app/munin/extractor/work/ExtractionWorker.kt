package app.munin.extractor.work

import android.content.Context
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
 * Tier-2 (deferred, night-batch) extraction worker. Runs under [ExtractionWork.tier2Constraints]
 * (charging + idle + unmetered) — the deferred point where the heavy on-device ML stages upgrade the
 * partial object the realtime tier produced.
 *
 * This is no longer a no-op: it DRAINS the durable [IngestionQueue] — claiming due jobs, running
 * [Tier2Upgrader] on each, and marking them complete/failed — so the crash-safe checkpoint is real
 * (before, the queue filled but was never emptied, so nothing was ever claimed/completed). The
 * upgrade currently uses the LLM ladder's deterministic rung; the generative Gemma-4-on-LiteRT path
 * is DEVICE-PROOF-PENDING. Never touches AICore/Gemini Nano (foreground-blocked).
 */
@HiltWorker
class ExtractionWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val queue: IngestionQueue,
        private val upgrader: Tier2Upgrader,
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
            // Thermal / battery envelope, now actually ENFORCED. It was previously
            // accounted and displayed only, so Tier-2 would run heavy ML on an already-hot phone —
            // which is slow, makes the heat worse, and is how a background app earns an OEM force-stop.
            // Deferring loses nothing: the queue is durable and WorkManager retries with backoff.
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

            var processed = 0
            var failed = 0
            var writeFailed = false
            // Drain in bounded batches. The loop is bounded three ways: the queue running
            // dry, a per-run job cap, and — critically — WorkManager's isStopped signal, so an OEM
            // constraint drop or the ~10-min execution cap makes us stand down cleanly (returning retry)
            // instead of spinning an unbounded while(true) past our window and getting force-killed.
            drain@ while (processed + failed < MAX_JOBS_PER_RUN) {
                if (isStopped) {
                    logger.i(TAG, "worker stopped mid-drain → retry; reaper reclaims any RUNNING job")
                    return Result.retry()
                }
                val batch = queue.claim(clock.now().toEpochMilli())
                if (batch.isEmpty()) break
                for (job in batch) {
                    if (isStopped) return Result.retry()
                    val spanId = job.watchSpanId
                    if (spanId == null) {
                        if (queue.complete(job.id).isFailure) writeFailed = true
                        continue
                    }
                    val outcome = upgrader.upgrade(spanId)
                    when (outcome) {
                        Tier2Upgrader.Outcome.UPGRADED,
                        Tier2Upgrader.Outcome.NO_TEXT,
                        Tier2Upgrader.Outcome.NO_MEMORY,
                        Tier2Upgrader.Outcome.UNGROUNDED, // non-retryable: won't ground on a re-run
                        Tier2Upgrader.Outcome.EXCLUDED_PURGED, // fail-closed purge succeeded
                        -> {
                            // Check the terminal-write result: if complete() failed, the
                            // job stays RUNNING and would strand — flag it so we return retry() and let
                            // the reaper + a re-run recover it, instead of falsely reporting success.
                            if (queue.complete(job.id).isFailure) writeFailed = true
                            processed++
                        }
                        Tier2Upgrader.Outcome.LLM_UNAVAILABLE,
                        Tier2Upgrader.Outcome.ERROR,
                        -> {
                            if (queue.fail(
                                    job.id,
                                    outcome.name,
                                    clock.now().toEpochMilli(),
                                ).isFailure
                            ) {
                                writeFailed = true
                            }
                            failed++
                        }
                    }
                }
            }

            telemetry.lifecycle(
                component = ComponentType.WORKER,
                label = "tier2-extraction",
                state = if (writeFailed) HealthState.DEGRADED else HealthState.HEALTHY,
                now = clock.now(),
                message = "drain done: processed=$processed failed=$failed writeFailed=$writeFailed",
                attributes = mapOf("processed" to processed.toString(), "failed" to failed.toString()),
            )
            logger.i(TAG, "tier-2 drain complete: processed=$processed failed=$failed writeFailed=$writeFailed")
            // A failed terminal write left a job stranded RUNNING — retry so it's recovered.
            return if (writeFailed) Result.retry() else Result.success()
        }

        private companion object {
            const val TAG = "ExtractionWorker"

            /** Per-run job cap — bounds a single worker invocation so it can never spin unbounded past
             *  its WorkManager window; remaining jobs drain on the next scheduled run. */
            const val MAX_JOBS_PER_RUN = 500
        }
    }
