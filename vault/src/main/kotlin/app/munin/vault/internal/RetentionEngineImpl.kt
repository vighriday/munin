package app.munin.vault.internal

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninError
import app.munin.core.common.asSuccess
import app.munin.core.database.dao.AiEventDao
import app.munin.core.database.dao.AuditDao
import app.munin.core.database.dao.IngestionJobDao
import app.munin.core.database.dao.MemoryDao
import app.munin.core.database.dao.UnlinkedSpanDao
import app.munin.core.model.MemoryId
import app.munin.core.model.SourceApp
import app.munin.observability.TelemetryBus
import app.munin.observability.data
import app.munin.observability.model.ComponentType
import app.munin.vault.RetentionEngine
import javax.inject.Inject

/**
 * Room-backed [RetentionEngine]. Hard-delete delegates to the single transactional DAO
 * method so the object and all dependents vanish atomically (zero orphans); the deletion is
 * recorded on the audit trail — deleting is itself an audited action.
 */
internal class RetentionEngineImpl
    @Inject
    constructor(
        private val memoryDao: MemoryDao,
        private val mediaBlobStore: MediaBlobStore,
        private val ingestionJobDao: IngestionJobDao,
        private val auditDao: AuditDao,
        private val aiEventDao: AiEventDao,
        private val unlinkedSpanDao: UnlinkedSpanDao,
        private val telemetry: TelemetryBus,
        private val clock: MuninClock,
    ) : RetentionEngine {
        override suspend fun hardDelete(id: MemoryId): AppResult<Unit> =
            runCatching { memoryDao.deleteWithDependents(id.value) }.fold(
                onSuccess = {
                    telemetry.data(
                        component = ComponentType.VAULT,
                        label = "retention.delete",
                        now = clock.now(),
                        message = "hard-deleted ${id.value} + dependents",
                        correlationId = id.value,
                    )
                    Unit.asSuccess()
                },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to hard-delete memory", it)) },
            )

        override suspend fun deleteFrom(app: SourceApp): AppResult<Int> =
            runCatching {
                val memories = memoryDao.deleteFromSource(app.name)
                // A reel that never became a memory is out of reach of the cascade above.
                val spans = unlinkedSpanDao.deleteFromSource(app.name)
                memories to spans
            }.fold(
                onSuccess = { (memories, spans) ->
                    telemetry.data(
                        component = ComponentType.VAULT,
                        label = "retention.delete_source",
                        now = clock.now(),
                        message =
                            "deleted $memories memories + dependents and $spans unlinked watch records " +
                                "from ${app.name}",
                        correlationId = null,
                    )
                    memories.asSuccess()
                },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to delete ${app.name} memories", it)) },
            )

        override suspend fun eraseEverything(): AppResult<Int> =
            runCatching {
                val removed = memoryDao.eraseEverything()
                // Blobs after the transaction commits: if the database erase fails, the media must
                // still belong to memories that still exist.
                val blobs = mediaBlobStore.deleteAll()
                removed to blobs
            }.fold(
                onSuccess = { (removed, blobs) ->
                    telemetry.data(
                        component = ComponentType.VAULT,
                        label = "retention.erase_all",
                        now = clock.now(),
                        message = "erased $removed memories and $blobs media blobs",
                        correlationId = null,
                    )
                    removed.asSuccess()
                },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to erase the vault", it)) },
            )

        override suspend fun purgeCapturedBefore(cutoffEpochMillis: Long): AppResult<Int> =
            runCatching {
                val memories =
                    memoryDao.deleteCapturedBefore(cutoffEpochMillis, RetentionEngine.RETENTION_SWEEP_LIMIT)
                // Spans with no memory are out of reach of the sweep above and would never expire.
                val spans =
                    unlinkedSpanDao.deleteBefore(cutoffEpochMillis, RetentionEngine.RETENTION_SWEEP_LIMIT)
                memories to spans
            }.fold(
                onSuccess = { (memories, spans) ->
                    // Only speak when something happened. A daily no-op sweep writing an audit row
                    // every day would bury the entries that matter under entries that do not.
                    if (memories + spans > 0) {
                        telemetry.data(
                            component = ComponentType.VAULT,
                            label = "retention.purge_expired",
                            now = clock.now(),
                            message =
                                "retention removed $memories memories and $spans unlinked watch records " +
                                    "captured before $cutoffEpochMillis",
                            correlationId = null,
                        )
                    }
                    (memories + spans).asSuccess()
                },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to apply the retention policy", it)) },
            )

        override suspend fun purgeTransient(olderThanEpochMillis: Long): AppResult<Int> =
            runCatching {
                val jobs = ingestionJobDao.purgeCompletedBefore(olderThanEpochMillis)
                val audit = auditDao.purgeOlderThan(olderThanEpochMillis)
                val ledger = aiEventDao.purgeOnDeviceBefore(olderThanEpochMillis)
                jobs + audit + ledger
            }.fold(
                onSuccess = { it.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to purge transient rows", it)) },
            )
    }
