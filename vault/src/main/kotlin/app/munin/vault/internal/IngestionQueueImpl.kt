package app.munin.vault.internal

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninError
import app.munin.core.common.asSuccess
import app.munin.core.database.dao.IngestionJobDao
import app.munin.core.database.entity.IngestionJobEntity
import app.munin.vault.EnqueueOutcome
import app.munin.vault.IngestionJob
import app.munin.vault.IngestionQueue
import app.munin.vault.IngestionStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * Room-backed [IngestionQueue] with exactly-once enqueue (idempotency-key IGNORE), claim →
 * complete/fail transitions, exponential backoff, and dead-lettering past [MAX_ATTEMPTS].
 * Pure policy — the WorkManager worker only orchestrates timing; correctness lives here and
 * is unit-testable with a fake DAO.
 */
internal class IngestionQueueImpl
    @Inject
    constructor(
        private val dao: IngestionJobDao,
        private val clock: MuninClock,
    ) : IngestionQueue {
        override suspend fun enqueue(job: IngestionJob): AppResult<EnqueueOutcome> =
            runCatching {
                val now = clock.now().toEpochMilli()
                val rowId =
                    dao.enqueue(
                        IngestionJobEntity(
                            id = job.id,
                            idempotencyKey = job.idempotencyKey,
                            watchSpanId = job.watchSpanId,
                            memoryId = job.memoryId,
                            status = IngestionStatus.PENDING.name,
                            attempts = 0,
                            createdAt = now,
                            updatedAt = now,
                            nextAttemptAt = now,
                            lastError = null,
                        ),
                    )
                if (rowId == -1L) EnqueueOutcome.DEDUPED else EnqueueOutcome.ENQUEUED
            }.fold(
                onSuccess = { it.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to enqueue ingestion job", it)) },
            )

        override suspend fun claim(
            now: Long,
            max: Int,
        ): List<IngestionJob> {
            // Reaper first: return jobs stranded RUNNING by a process death / OEM kill /
            // failed terminal write back to PENDING so they can be re-claimed, before we select the batch.
            dao.reclaimStaleRunning(now = now, leaseCutoff = now - LEASE_MS)

            val due = dao.claimBatch(now = now, limit = max)
            // Atomically claim each row: only KEEP jobs this drainer actually won (claimOne affected 1
            // row). A concurrent whole-queue drainer that raced us on the same PENDING rows loses the
            // conditional UPDATE and we drop those here, so the expensive Tier-2 upgrade runs once
            // — no more SELECT-then-unconditional-UPDATE double-processing.
            return due.mapNotNull { entity ->
                val won = dao.claimOne(id = entity.id, now = now) == 1
                if (won) entity.toDomain().copy(status = IngestionStatus.RUNNING) else null
            }
        }

        override suspend fun complete(jobId: String): AppResult<Unit> =
            runCatching {
                val now = clock.now().toEpochMilli()
                val current = dao.getById(jobId) ?: return@runCatching
                dao.updateProgress(
                    id = jobId,
                    status = IngestionStatus.DONE.name,
                    attempts = current.attempts,
                    updatedAt = now,
                    nextAttemptAt = current.nextAttemptAt,
                    lastError = null,
                )
            }.fold(
                onSuccess = { Unit.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to complete ingestion job", it)) },
            )

        override suspend fun fail(
            jobId: String,
            error: String,
            now: Long,
        ): AppResult<Boolean> =
            runCatching {
                val current = dao.getById(jobId) ?: return@runCatching false
                val attempts = current.attempts + 1
                val willRetry = attempts < MAX_ATTEMPTS
                dao.updateProgress(
                    id = jobId,
                    status = if (willRetry) IngestionStatus.PENDING.name else IngestionStatus.DEAD.name,
                    attempts = attempts,
                    updatedAt = now,
                    nextAttemptAt = if (willRetry) now + backoffMs(attempts) else current.nextAttemptAt,
                    lastError = error,
                )
                willRetry
            }.fold(
                onSuccess = { it.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to fail ingestion job", it)) },
            )

        override suspend fun defer(
            jobId: String,
            now: Long,
            until: Long,
        ): AppResult<Unit> =
            runCatching {
                val current = dao.getById(jobId) ?: return@runCatching
                dao.updateProgress(
                    id = jobId,
                    status = IngestionStatus.PENDING.name,
                    attempts = current.attempts,
                    updatedAt = now,
                    nextAttemptAt = until,
                    lastError = IngestionQueue.DEFERRED,
                )
            }.fold(
                onSuccess = { Unit.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to defer ingestion job", it)) },
            )

        override suspend fun claimForCatchUp(
            now: Long,
            max: Int,
        ): List<IngestionJob> {
            dao.reclaimStaleRunning(now = now, leaseCutoff = now - LEASE_MS)
            return dao.catchUpBatch(now = now, deferred = IngestionQueue.DEFERRED, limit = max).mapNotNull { entity ->
                val won = dao.claimOne(id = entity.id, now = now) == 1
                if (won) entity.toDomain().copy(status = IngestionStatus.RUNNING) else null
            }
        }

        override suspend fun catchUpCount(now: Long): Long = dao.countCatchUp(now, IngestionQueue.DEFERRED)

        override fun observeRecent(limit: Int): Flow<List<IngestionJob>> =
            dao.observeRecent(limit).map { rows -> rows.map { it.toDomain() } }

        override suspend fun pendingCount(): Long = dao.countByStatus(IngestionStatus.PENDING.name)

        /** Exponential backoff capped at [MAX_BACKOFF_MS]: 30s, 60s, 120s, … */
        private fun backoffMs(attempts: Int): Long {
            val base = BASE_BACKOFF_MS shl (attempts - 1).coerceIn(0, MAX_SHIFT)
            return base.coerceAtMost(MAX_BACKOFF_MS)
        }

        private companion object {
            const val MAX_ATTEMPTS = 5
            const val BASE_BACKOFF_MS = 30_000L
            const val MAX_BACKOFF_MS = 3_600_000L
            const val MAX_SHIFT = 20

            /** How long a job may stay RUNNING before the reaper reclaims it. Comfortably longer than
             *  WorkManager's ~10-min execution cap so a still-live worker is never reclaimed under it. */
            const val LEASE_MS = 15 * 60 * 1000L
        }
    }

private fun IngestionJobEntity.toDomain(): IngestionJob =
    IngestionJob(
        id = id,
        idempotencyKey = idempotencyKey,
        watchSpanId = watchSpanId,
        memoryId = memoryId,
        status = runCatching { enumValueOf<IngestionStatus>(status) }.getOrDefault(IngestionStatus.PENDING),
        attempts = attempts,
        lastError = lastError,
    )
