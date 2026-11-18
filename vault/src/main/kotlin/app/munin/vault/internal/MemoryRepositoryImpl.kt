package app.munin.vault.internal

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninError
import app.munin.core.common.asSuccess
import app.munin.core.database.dao.MemoryDao
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import app.munin.observability.TelemetryBus
import app.munin.observability.data
import app.munin.observability.lifecycle
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.vault.MemoryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * Room-backed [MemoryRepository]. Kept `internal` — bound to the interface via Hilt.
 * Every write reports to the observability bus so the God View shows the Vault as a live
 * process and every persisted/deleted Memory Object lands in the audit trail.
 */
internal class MemoryRepositoryImpl
    @Inject
    constructor(
        private val memoryDao: MemoryDao,
        private val telemetry: TelemetryBus,
        private val clock: MuninClock,
    ) : MemoryRepository {
        override fun observeRecent(limit: Int): Flow<List<MemoryObject>> =
            memoryDao.observeRecent(limit).map { rows -> rows.map { it.toDomain() } }

        override fun observeRecentNonSensitive(limit: Int): Flow<List<MemoryObject>> =
            memoryDao.observeRecentNonSensitive(limit).map { rows -> rows.map { it.toDomain() } }

        override fun observeCount(): Flow<Int> = memoryDao.observeCount()

        override suspend fun countCapturedBetween(
            fromMs: Long,
            toMs: Long,
        ): Int = memoryDao.countCapturedBetween(fromMs, toMs)

        override suspend fun getById(id: MemoryId): MemoryObject? = memoryDao.getById(id.value)?.toDomain()

        override suspend fun findByContentFingerprint(fingerprint: String): MemoryObject? =
            memoryDao.findByFingerprint(fingerprint)?.toDomain()

        override suspend fun incrementWatchCount(id: MemoryId): AppResult<Unit> =
            runCatching { memoryDao.incrementWatchCount(id.value, clock.now().toEpochMilli()) }.fold(
                onSuccess = { Unit.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to bump watch count", it)) },
            )

        override suspend fun searchLexical(
            query: String,
            limit: Int,
        ): List<MemoryId> =
            runCatching { memoryDao.searchFts(query, limit).map(::MemoryId) }
                .getOrDefault(emptyList())

        override suspend fun save(memory: MemoryObject): AppResult<Unit> =
            // Populate the FTS index in the same transaction as the row so the lexical leg never
            // drifts from the source table (Recall's lexical leg).
            runCatching { memoryDao.upsertWithFts(memory.toEntity(), memory.toFtsEntity()) }.fold(
                onSuccess = {
                    telemetry.data(
                        component = ComponentType.VAULT,
                        label = "vault",
                        now = clock.now(),
                        message = "saved ${memory.id.value}",
                        correlationId = memory.id.value,
                        attributes =
                            mapOf(
                                "sourceApp" to memory.sourceApp.name,
                                "kind" to memory.extractionKind.name,
                                "hasSummary" to (memory.summary != null).toString(),
                            ),
                    )
                    Unit.asSuccess()
                },
                onFailure = {
                    telemetry.lifecycle(
                        component = ComponentType.VAULT,
                        label = "vault",
                        state = HealthState.FAILED,
                        now = clock.now(),
                        message = "save failed: ${it.message}",
                    )
                    AppResult.Failure(MuninError.Storage("failed to save memory", it))
                },
            )

        override suspend fun saveWithSpanLink(
            memory: MemoryObject,
            spanId: String,
        ): AppResult<Unit> =
            runCatching { memoryDao.saveMemoryWithLink(memory.toEntity(), memory.toFtsEntity(), spanId) }.fold(
                onSuccess = {
                    telemetry.data(
                        component = ComponentType.VAULT,
                        label = "vault",
                        now = clock.now(),
                        message = "saved+linked ${memory.id.value}",
                        correlationId = memory.id.value,
                        attributes = mapOf("sourceApp" to memory.sourceApp.name),
                    )
                    Unit.asSuccess()
                },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to save+link memory", it)) },
            )

        override suspend fun delete(id: MemoryId): AppResult<Unit> =
            // Use the transactional cascade, not a bare deleteById: the latter left the memory's
            // watch spans, capture events, FTS row, embedding, and ingestion jobs orphaned. This is
            // the single delete path, so every delete now removes dependents atomically.
            runCatching { memoryDao.deleteWithDependents(id.value) }.fold(
                onSuccess = {
                    telemetry.data(
                        component = ComponentType.VAULT,
                        label = "vault",
                        now = clock.now(),
                        message = "deleted ${id.value}",
                        correlationId = id.value,
                    )
                    Unit.asSuccess()
                },
                onFailure = {
                    telemetry.lifecycle(
                        component = ComponentType.VAULT,
                        label = "vault",
                        state = HealthState.FAILED,
                        now = clock.now(),
                        message = "delete failed: ${it.message}",
                    )
                    AppResult.Failure(MuninError.Storage("failed to delete memory", it))
                },
            )
    }
