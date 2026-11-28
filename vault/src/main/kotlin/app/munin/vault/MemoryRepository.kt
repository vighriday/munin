package app.munin.vault

import app.munin.core.common.AppResult
import app.munin.core.model.MemoryId
import app.munin.core.model.MemoryObject
import kotlinx.coroutines.flow.Flow

/**
 * The Vault's public domain surface for Memory Objects — the canonical read/write
 * API other subsystems and features depend on. The implementation is `internal`;
 * only this interface crosses the module boundary.
 */
interface MemoryRepository {
    /** Most-recent Memory Objects, newest first, as a reactive stream. NOT sensitivity-gated — the
     *  God View "Consumed" surface honestly shows everything captured on-device. For a user-facing
     *  summary surface use [observeRecentNonSensitive]. */
    fun observeRecent(limit: Int = DEFAULT_LIMIT): Flow<List<MemoryObject>>

    /** Like [observeRecent] but sensitivity-gated (excludes HEALTH/FINANCIAL/SEXUAL/MINOR) — for
     *  surfaces that render a memory's summary/text outside the God View (e.g. the Home briefing). */
    fun observeRecentNonSensitive(limit: Int = DEFAULT_LIMIT): Flow<List<MemoryObject>>

    /** Live count of stored Memory Objects. */
    fun observeCount(): Flow<Int>

    /** Count of memories captured in [fromMs, toMs) — the Home "today" briefing count. */
    suspend fun countCapturedBetween(
        fromMs: Long,
        toMs: Long,
    ): Int

    suspend fun getById(id: MemoryId): MemoryObject?

    /** The canonical Memory Object for a content fingerprint, or null (the dedup lookup). */
    suspend fun findByContentFingerprint(fingerprint: String): MemoryObject?

    /** Lexical FTS MATCH over indexed text, most matches first (Recall's lexical leg). Ids only. */
    suspend fun searchLexical(
        query: String,
        limit: Int = DEFAULT_LIMIT,
    ): List<MemoryId>

    /** Rewatch: bump the watch count of an existing canonical Memory Object. */
    suspend fun incrementWatchCount(id: MemoryId): AppResult<Unit>

    suspend fun save(memory: MemoryObject): AppResult<Unit>

    /**
     * Atomically persist [memory] (+ its FTS index) AND link [spanId] to it in one transaction
     * (no orphaned partial state). The embedding is written separately, post-commit.
     */
    suspend fun saveWithSpanLink(
        memory: MemoryObject,
        spanId: String,
    ): AppResult<Unit>

    suspend fun delete(id: MemoryId): AppResult<Unit>

    companion object {
        const val DEFAULT_LIMIT = 50
    }
}
