package app.munin.vault

import app.munin.core.common.AppResult
import kotlinx.coroutines.flow.Flow

/**
 * The Vault's durable enrichment queue. The
 * Recorder enqueues an [IngestionJob] on span close; a WorkManager drainer claims due jobs
 * and advances them. Exactly-once via an idempotency key, retried with backoff, dead-lettered
 * after a max attempt count — and it survives process death because it is a table.
 */
interface IngestionQueue {
    /** Enqueue a job; a duplicate [IngestionJob.idempotencyKey] is a no-op (returns Deduped). */
    suspend fun enqueue(job: IngestionJob): AppResult<EnqueueOutcome>

    /** Claim up to [max] due jobs, marking them RUNNING atomically per job. */
    suspend fun claim(
        now: Long,
        max: Int = DEFAULT_BATCH,
    ): List<IngestionJob>

    /** Mark a claimed job successfully processed. */
    suspend fun complete(jobId: String): AppResult<Unit>

    /**
     * Record a failed attempt: re-queues with backoff, or dead-letters once attempts exceed
     * [maxAttempts]. Returns whether the job will be retried.
     */
    suspend fun fail(
        jobId: String,
        error: String,
        now: Long,
    ): AppResult<Boolean>

    /**
     * Put a claimed job back without counting an attempt. Its work has to wait, for the foreground or a
     * charger, and nothing failed. It is due again at [until]; the foreground catch-up may take it sooner.
     */
    suspend fun defer(
        jobId: String,
        now: Long,
        until: Long,
    ): AppResult<Unit>

    /**
     * Claim up to [max] jobs for the foreground catch-up: due or deferred, saved and rewatched reels first,
     * then the newest.
     */
    suspend fun claimForCatchUp(
        now: Long,
        max: Int = CATCH_UP_BATCH,
    ): List<IngestionJob>

    /** How many jobs the foreground catch-up could take now. */
    suspend fun catchUpCount(now: Long): Long

    fun observeRecent(limit: Int = DEFAULT_BATCH): Flow<List<IngestionJob>>

    suspend fun pendingCount(): Long

    companion object {
        const val DEFAULT_BATCH = 20
        const val CATCH_UP_BATCH = 4

        /** The `lastError` of a deferred job, which is waiting rather than failing. */
        const val DEFERRED = "deferred"
    }
}

/** A unit of deferred enrichment work. [idempotencyKey] dedupes re-submissions. */
data class IngestionJob(
    val id: String,
    val idempotencyKey: String,
    val watchSpanId: String? = null,
    val memoryId: String? = null,
    val status: IngestionStatus = IngestionStatus.PENDING,
    val attempts: Int = 0,
    val lastError: String? = null,
)

enum class IngestionStatus { PENDING, RUNNING, DONE, FAILED, DEAD }

enum class EnqueueOutcome { ENQUEUED, DEDUPED }
