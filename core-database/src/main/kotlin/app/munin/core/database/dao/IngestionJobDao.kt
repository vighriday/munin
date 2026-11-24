package app.munin.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.munin.core.database.entity.IngestionJobEntity
import kotlinx.coroutines.flow.Flow

/**
 * Durable ingestion-queue access. Enqueue is idempotent (IGNORE on a
 * duplicate idempotency key), claiming is status-guarded, and terminal transitions record
 * outcome. The drainer polls [claimBatch] for due PENDING jobs and advances each.
 */
@Dao
interface IngestionJobDao {
    /** Idempotent enqueue: a duplicate idempotency_key is ignored (returns -1 rowId). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(job: IngestionJobEntity): Long

    @Query("SELECT * FROM ingestion_job WHERE id = :id")
    suspend fun getById(id: String): IngestionJobEntity?

    @Query("SELECT * FROM ingestion_job WHERE idempotency_key = :key")
    suspend fun getByKey(key: String): IngestionJobEntity?

    /** Due, not-yet-terminal jobs the drainer may run now, oldest first. */
    @Query(
        "SELECT * FROM ingestion_job WHERE status = :pending AND next_attempt_at <= :now " +
            "ORDER BY created_at ASC LIMIT :limit",
    )
    suspend fun claimBatch(
        now: Long,
        limit: Int,
        pending: String = "PENDING",
    ): List<IngestionJobEntity>

    /**
     * The foreground catch-up's next jobs: PENDING and either due or deferred to the foreground. Saved and
     * rewatched reels come first, then the newest.
     */
    @Query(
        "SELECT ij.* FROM ingestion_job ij " +
            "LEFT JOIN watch_span ws ON ws.id = ij.watch_span_id " +
            "LEFT JOIN memory_object mo ON mo.id = ws.memory_id " +
            "WHERE ij.status = 'PENDING' AND (ij.next_attempt_at <= :now OR ij.last_error = :deferred) " +
            "ORDER BY CASE WHEN (',' || IFNULL(ws.interactions, '') || ',') LIKE '%,SAVE,%' " +
            "OR ws.was_replayed = 1 OR IFNULL(mo.watch_count, 1) > 1 THEN 0 ELSE 1 END, " +
            "IFNULL(ws.enter_at, ij.created_at) DESC LIMIT :limit",
    )
    suspend fun catchUpBatch(
        now: Long,
        deferred: String,
        limit: Int,
    ): List<IngestionJobEntity>

    /** How many jobs the foreground catch-up could take now. */
    @Query(
        "SELECT COUNT(*) FROM ingestion_job WHERE status = 'PENDING' " +
            "AND (next_attempt_at <= :now OR last_error = :deferred)",
    )
    suspend fun countCatchUp(
        now: Long,
        deferred: String,
    ): Long

    /**
     * Atomically claim a single job: flip PENDING→RUNNING ONLY if it is still PENDING.
     * Returns the affected-row count — 1 means THIS drainer won the row, 0 means another drainer already
     * claimed it (or it moved to a terminal state). This closes the SELECT-then-UPDATE race where two
     * concurrent whole-queue drainers both claimed the same rows and ran the expensive Tier-2 upgrade
     * twice.
     */
    @Query(
        "UPDATE ingestion_job SET status = 'RUNNING', updated_at = :now " +
            "WHERE id = :id AND status = 'PENDING'",
    )
    suspend fun claimOne(
        id: String,
        now: Long,
    ): Int

    /**
     * Reaper: reclaim jobs stuck RUNNING past the lease cutoff — process death mid-upgrade
     * (WorkManager ~10-min cap, OEM kill), a dropped charging/idle constraint, or a terminal write that
     * failed. Without this a RUNNING job is never retried (claimBatch only selects PENDING) and its reel
     * is permanently un-enriched, breaking the queue's "survives process death" contract. Bumps attempts
     * so a genuinely poisonous job still eventually dead-letters via the normal MAX_ATTEMPTS path.
     */
    @Query(
        "UPDATE ingestion_job SET status = 'PENDING', attempts = attempts + 1, " +
            "next_attempt_at = :now, updated_at = :now, last_error = 'reclaimed: stale RUNNING lease' " +
            "WHERE status = 'RUNNING' AND updated_at < :leaseCutoff",
    )
    suspend fun reclaimStaleRunning(
        now: Long,
        leaseCutoff: Long,
    ): Int

    @Query(
        "UPDATE ingestion_job SET status = :status, attempts = :attempts, updated_at = :updatedAt, " +
            "next_attempt_at = :nextAttemptAt, last_error = :lastError WHERE id = :id",
    )
    suspend fun updateProgress(
        id: String,
        status: String,
        attempts: Int,
        updatedAt: Long,
        nextAttemptAt: Long,
        lastError: String?,
    )

    @Query("SELECT COUNT(*) FROM ingestion_job WHERE status = :status")
    suspend fun countByStatus(status: String): Long

    @Query("SELECT * FROM ingestion_job ORDER BY updated_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<IngestionJobEntity>>

    /**
     * Remove terminal jobs (DONE and DEAD) older than a cutoff — queue hygiene. DEAD jobs
     * are common when the model never provisions; the old query only deleted DONE, so DEAD rows
     * accumulated forever and bloated the encrypted DB, slowing claimBatch/observeRecent on budget phones.
     */
    @Query("DELETE FROM ingestion_job WHERE status IN ('DONE', 'DEAD') AND updated_at < :cutoff")
    suspend fun purgeCompletedBefore(cutoff: Long): Int
}
