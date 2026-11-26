package app.munin.vault.fakes

import app.munin.core.database.dao.CaptureSessionDao
import app.munin.core.database.dao.EmbeddingDao
import app.munin.core.database.dao.IngestionJobDao
import app.munin.core.database.dao.VectorEmbeddingDao
import app.munin.core.database.entity.CaptureSessionEntity
import app.munin.core.database.entity.EmbeddingEntity
import app.munin.core.database.entity.IngestionJobEntity
import app.munin.core.database.entity.VectorEmbeddingEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** In-memory [IngestionJobDao] honoring the idempotency-key uniqueness + status/backoff queries. */
class FakeIngestionJobDao : IngestionJobDao {
    private val rows = LinkedHashMap<String, IngestionJobEntity>()

    override suspend fun enqueue(job: IngestionJobEntity): Long {
        if (rows.values.any { it.idempotencyKey == job.idempotencyKey }) return -1L
        rows[job.id] = job
        return rows.size.toLong()
    }

    override suspend fun getById(id: String): IngestionJobEntity? = rows[id]

    override suspend fun getByKey(key: String): IngestionJobEntity? =
        rows.values.firstOrNull { it.idempotencyKey == key }

    override suspend fun claimBatch(
        now: Long,
        limit: Int,
        pending: String,
    ): List<IngestionJobEntity> =
        rows.values
            .filter { it.status == pending && it.nextAttemptAt <= now }
            .sortedBy { it.createdAt }
            .take(limit)

    /** No spans here, so the catch-up order falls back to newest first. */
    override suspend fun catchUpBatch(
        now: Long,
        deferred: String,
        limit: Int,
    ): List<IngestionJobEntity> =
        rows.values
            .filter { it.status == "PENDING" && (it.nextAttemptAt <= now || it.lastError == deferred) }
            .sortedByDescending { it.createdAt }
            .take(limit)

    override suspend fun countCatchUp(
        now: Long,
        deferred: String,
    ): Long = catchUpBatch(now, deferred, Int.MAX_VALUE).size.toLong()

    override suspend fun updateProgress(
        id: String,
        status: String,
        attempts: Int,
        updatedAt: Long,
        nextAttemptAt: Long,
        lastError: String?,
    ) {
        val cur = rows[id] ?: return
        rows[id] =
            cur.copy(
                status = status,
                attempts = attempts,
                updatedAt = updatedAt,
                nextAttemptAt = nextAttemptAt,
                lastError = lastError,
            )
    }

    override suspend fun claimOne(
        id: String,
        now: Long,
    ): Int {
        val cur = rows[id] ?: return 0
        if (cur.status != "PENDING") return 0 // atomic guard: only claim a still-PENDING row
        rows[id] = cur.copy(status = "RUNNING", updatedAt = now)
        return 1
    }

    override suspend fun reclaimStaleRunning(
        now: Long,
        leaseCutoff: Long,
    ): Int {
        val stale = rows.values.filter { it.status == "RUNNING" && it.updatedAt < leaseCutoff }
        stale.forEach {
            rows[it.id] =
                it.copy(
                    status = "PENDING",
                    attempts = it.attempts + 1,
                    nextAttemptAt = now,
                    updatedAt = now,
                    lastError = "reclaimed: stale RUNNING lease",
                )
        }
        return stale.size
    }

    override suspend fun countByStatus(status: String): Long = rows.values.count { it.status == status }.toLong()

    override fun observeRecent(limit: Int): Flow<List<IngestionJobEntity>> =
        flowOf(
            rows.values.toList().takeLast(limit),
        )

    override suspend fun purgeCompletedBefore(cutoff: Long): Int {
        val toRemove = rows.values.filter { it.status == "DONE" && it.updatedAt < cutoff }.map { it.id }
        toRemove.forEach { rows.remove(it) }
        return toRemove.size
    }
}

/** In-memory [EmbeddingDao]. */
class FakeEmbeddingDao : EmbeddingDao {
    private val rows = LinkedHashMap<String, EmbeddingEntity>()

    override suspend fun upsert(entity: EmbeddingEntity) {
        rows[entity.memoryId] = entity
    }

    override suspend fun getById(memoryId: String): EmbeddingEntity? = rows[memoryId]

    override suspend fun allWithDims(dims: Int): List<EmbeddingEntity> = rows.values.filter { it.dims == dims }

    override suspend fun count(): Long = rows.size.toLong()

    override suspend fun deleteById(memoryId: String) {
        rows.remove(memoryId)
    }
}

/** In-memory [VectorEmbeddingDao] keyed by the (memory, space, extractorVersion) uniqueness. */
class FakeVectorEmbeddingDao : VectorEmbeddingDao {
    private val rows = LinkedHashMap<String, VectorEmbeddingEntity>()

    private fun key(e: VectorEmbeddingEntity) = "${e.memoryObjectId}|${e.space}|${e.extractorVersion}"

    override suspend fun upsert(entity: VectorEmbeddingEntity) {
        rows[key(entity)] = entity // REPLACE on the logical unique key, mirroring the table constraint
    }

    override suspend fun allBySpace(space: String): List<VectorEmbeddingEntity> =
        rows.values.filter { it.space == space }

    override suspend fun getByMemoryAndSpace(
        memoryObjectId: String,
        space: String,
    ): VectorEmbeddingEntity? = rows.values.firstOrNull { it.memoryObjectId == memoryObjectId && it.space == space }

    override suspend fun count(): Long = rows.size.toLong()

    override suspend fun deleteByMemory(memoryObjectId: String) {
        rows.values.removeAll { it.memoryObjectId == memoryObjectId }
    }
}

/** In-memory [CaptureSessionDao]. */
class FakeCaptureSessionDao : CaptureSessionDao {
    val rows = LinkedHashMap<String, CaptureSessionEntity>()

    override suspend fun insertIfAbsent(entity: CaptureSessionEntity) {
        rows.putIfAbsent(entity.id, entity) // create-only, mirrors OnConflictStrategy.IGNORE
    }

    override suspend fun getById(id: String): CaptureSessionEntity? = rows[id]

    override fun observeRecent(limit: Int): Flow<List<CaptureSessionEntity>> =
        flowOf(rows.values.sortedByDescending { it.startedAt }.take(limit))

    override suspend fun markEnded(
        id: String,
        endedAt: Long,
    ) {
        rows[id]?.let { rows[id] = it.copy(endedAt = endedAt) }
    }

    override suspend fun incrementReelCount(id: String): Int {
        val row = rows[id] ?: return 0
        rows[id] = row.copy(reelCount = row.reelCount + 1)
        return 1
    }

    /** This fake holds no spans, so a stale session ends at its start, as the real query does without any. */
    override suspend fun closeStale(keepId: String?): Int {
        val stale = rows.values.filter { it.endedAt == null && it.id != keepId }
        stale.forEach { rows[it.id] = it.copy(endedAt = it.startedAt) }
        return stale.size
    }

    override suspend fun count(): Long = rows.size.toLong()
}
