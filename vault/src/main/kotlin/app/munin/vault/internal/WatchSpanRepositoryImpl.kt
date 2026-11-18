package app.munin.vault.internal

import app.munin.core.common.AppResult
import app.munin.core.common.MuninClock
import app.munin.core.common.MuninError
import app.munin.core.common.asSuccess
import app.munin.core.database.dao.WatchSpanDao
import app.munin.core.model.SessionId
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import app.munin.observability.TelemetryBus
import app.munin.observability.data
import app.munin.observability.model.ComponentType
import app.munin.vault.WatchSpanRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Room-backed [WatchSpanRepository]. Reports each persisted span to the God View bus. */
internal class WatchSpanRepositoryImpl
    @Inject
    constructor(
        private val dao: WatchSpanDao,
        private val telemetry: TelemetryBus,
        private val clock: MuninClock,
    ) : WatchSpanRepository {
        override suspend fun save(span: WatchSpan): AppResult<Unit> =
            runCatching { dao.upsert(span.toEntity()) }.fold(
                onSuccess = {
                    // Telemetry is exportable diagnostics — it must carry NO behavioral values.
                    // dwell/attention are a psychological profile; the audit
                    // trail records only that a span was persisted, keyed by opaque id. The coarse
                    // dwell BUCKET is non-identifying and useful for health triage, so it is the
                    // only attention-derived attribute allowed here.
                    telemetry.data(
                        component = ComponentType.VAULT,
                        label = "watchspan.persist",
                        now = clock.now(),
                        message = "persisted span ${span.id.value}",
                        correlationId = span.id.value,
                        sessionId = span.sessionId.value,
                        attributes = mapOf("dwellBucket" to span.attention.dwellBucket.name),
                    )
                    Unit.asSuccess()
                },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to save watch span", it)) },
            )

        override suspend fun getById(id: WatchSpanId): WatchSpan? = dao.getById(id.value)?.toDomain()

        override suspend fun forSession(sessionId: SessionId): List<WatchSpan> =
            dao.forSession(sessionId.value).map { it.toDomain() }

        override fun observeRecent(limit: Int): Flow<List<WatchSpan>> =
            dao.observeRecent(limit).map { rows -> rows.map { it.toDomain() } }

        override suspend fun between(
            fromMs: Long,
            toMs: Long,
            limit: Int,
        ): List<WatchSpan> = dao.spansBetween(fromMs, toMs, limit).map { it.toDomain() }

        override suspend fun recentSnapshot(limit: Int): List<WatchSpan> =
            dao.observeRecent(limit).first().map { it.toDomain() }

        override suspend fun topByAttention(limit: Int): List<String> =
            runCatching { dao.topByAttention(limit) }.getOrDefault(emptyList())

        override suspend fun linkToMemory(
            spanId: WatchSpanId,
            memoryId: String,
        ): AppResult<Unit> =
            runCatching { dao.linkToMemory(spanId.value, memoryId) }.fold(
                onSuccess = { Unit.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to link span to memory", it)) },
            )
    }
