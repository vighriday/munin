package app.munin.vault.internal

import app.munin.core.common.AppResult
import app.munin.core.common.MuninError
import app.munin.core.common.asSuccess
import app.munin.core.database.dao.CaptureSessionDao
import app.munin.core.database.entity.CaptureSessionEntity
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import app.munin.vault.CaptureSession
import app.munin.vault.SessionRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Room-backed [SessionRepository]. */
internal class SessionRepositoryImpl
    @Inject
    constructor(
        private val dao: CaptureSessionDao,
    ) : SessionRepository {
        override suspend fun start(session: CaptureSession): AppResult<Unit> =
            runCatching { dao.insertIfAbsent(session.toEntity()) }.fold(
                onSuccess = { Unit.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to start session", it)) },
            )

        override suspend fun end(
            id: SessionId,
            endedAtMs: Long,
        ): AppResult<Unit> =
            runCatching { dao.markEnded(id.value, endedAtMs) }.fold(
                onSuccess = { Unit.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to end session", it)) },
            )

        override suspend fun incrementReelCount(id: SessionId): AppResult<Unit> =
            runCatching { dao.incrementReelCount(id.value) }.fold(
                onSuccess = { rows ->
                    if (rows > 0) {
                        Unit.asSuccess()
                    } else {
                        AppResult.Failure(MuninError.Storage("reel-count bump matched no session row: ${id.value}"))
                    }
                },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to bump reel count", it)) },
            )

        override suspend fun closeStale(keepOpen: SessionId?): AppResult<Int> =
            runCatching { dao.closeStale(keepOpen?.value) }.fold(
                onSuccess = { closed -> closed.asSuccess() },
                onFailure = { AppResult.Failure(MuninError.Storage("failed to close stale sessions", it)) },
            )

        override fun observeRecent(limit: Int): Flow<List<CaptureSession>> =
            dao.observeRecent(limit).map { rows -> rows.map { it.toDomain() } }

        override suspend fun count(): Long = dao.count()
    }

private fun CaptureSession.toEntity(): CaptureSessionEntity =
    CaptureSessionEntity(
        id = id.value,
        sourceApp = sourceApp.name,
        packageName = packageName,
        startedAt = startedAtMs,
        endedAt = endedAtMs,
        reelCount = reelCount,
    )

private fun CaptureSessionEntity.toDomain(): CaptureSession =
    CaptureSession(
        id = SessionId(id),
        sourceApp = runCatching { enumValueOf<SourceApp>(sourceApp) }.getOrDefault(SourceApp.UNKNOWN),
        packageName = packageName,
        startedAtMs = startedAt,
        endedAtMs = endedAt,
        reelCount = reelCount,
    )
