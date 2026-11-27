package app.munin.vault

import app.munin.core.common.AppResult
import app.munin.core.model.SessionId
import app.munin.core.model.SourceApp
import kotlinx.coroutines.flow.Flow

/**
 * Persists capture **sessions** — the timestamped scroll-sitting blocks the God View "Consumed"
 * panel groups by. The Recorder opens a session on the first event of a
 * sitting, bumps its reel count as spans are ingested, and closes it when the sitting ends.
 */
interface SessionRepository {
    /** Create (or replace) a session row when a new sitting begins. */
    suspend fun start(session: CaptureSession): AppResult<Unit>

    /** Mark a session finished (sets its end timestamp). */
    suspend fun end(
        id: SessionId,
        endedAtMs: Long,
    ): AppResult<Unit>

    /** Increment a session's denormalized reel tally (called per ingested WatchSpan). */
    suspend fun incrementReelCount(id: SessionId): AppResult<Unit>

    /**
     * End every session still marked open except [keepOpen], at its last saved reel's exit, or at its
     * start when it saved none. A process death leaves the sitting it interrupted open, and without this
     * it would show as in progress forever. Returns how many sessions were closed.
     */
    suspend fun closeStale(keepOpen: SessionId?): AppResult<Int>

    /** Newest-first sessions for the panel (grouped by app in the UI). */
    fun observeRecent(limit: Int = DEFAULT_LIMIT): Flow<List<CaptureSession>>

    suspend fun count(): Long

    companion object {
        const val DEFAULT_LIMIT = 100
    }
}

/** A capture session: one continuous scroll sitting in one app. */
data class CaptureSession(
    val id: SessionId,
    val sourceApp: SourceApp,
    val packageName: String,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val reelCount: Int,
) {
    val isActive: Boolean get() = endedAtMs == null
}
