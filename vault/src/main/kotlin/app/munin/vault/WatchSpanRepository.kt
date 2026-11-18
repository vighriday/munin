package app.munin.vault

import app.munin.core.common.AppResult
import app.munin.core.model.SessionId
import app.munin.core.model.WatchSpan
import app.munin.core.model.WatchSpanId
import kotlinx.coroutines.flow.Flow

/**
 * The Vault's write path for [WatchSpan]s — the Segmenter persists each span here
 * synchronously on close. Doubles as a [app.munin.segmenter.WatchSpanSink]
 * target once wired. Reads back by session or as a live recent stream for the God View.
 */
interface WatchSpanRepository {
    suspend fun save(span: WatchSpan): AppResult<Unit>

    suspend fun getById(id: WatchSpanId): WatchSpan?

    suspend fun forSession(sessionId: SessionId): List<WatchSpan>

    fun observeRecent(limit: Int = DEFAULT_LIMIT): Flow<List<WatchSpan>>

    /** A one-shot snapshot of the most-recent spans (automation T1 suggestion inputs; no live stream needed). */
    suspend fun recentSnapshot(limit: Int = DEFAULT_LIMIT): List<WatchSpan>

    /** Spans in the window [fromMs, toMs) — the weekly-comparison read (inclusive start, exclusive end). */
    suspend fun between(
        fromMs: Long,
        toMs: Long,
        limit: Int = WINDOW_LIMIT,
    ): List<WatchSpan>

    /** Memory ids ranked by summed attention then recency — Recall's behavioral leg. */
    suspend fun topByAttention(limit: Int = DEFAULT_LIMIT): List<String>

    /** Link a span to the Memory Object later minted from it. */
    suspend fun linkToMemory(
        spanId: WatchSpanId,
        memoryId: String,
    ): AppResult<Unit>

    companion object {
        const val DEFAULT_LIMIT = 50

        /** A week of heavy scrolling is well under this; bounds the weekly window against OOM. */
        const val WINDOW_LIMIT = 5000
    }
}
