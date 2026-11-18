package app.munin.observability

import app.munin.observability.model.AuditRecord
import kotlinx.coroutines.flow.Flow

/**
 * The durable, append-only record of everything the system did — persisted, ordered,
 * queryable, exportable. The panel reads its live tail; audits/exports read its history.
 */
interface AuditTrail {
    /** Persist one record. Called by the audit writer as it drains the telemetry bus. */
    suspend fun record(record: AuditRecord)

    /** Newest-first live tail for the panel's activity strip. */
    fun observeRecent(limit: Int = DEFAULT_TAIL): Flow<List<AuditRecord>>

    /** Whole history in stable order, streamed in pages to bound memory (oldest-first). */
    suspend fun export(pageSize: Int = DEFAULT_PAGE): List<AuditRecord>

    /** History for one capture session — the record of a single doomscroll run. */
    suspend fun exportSession(sessionId: String): List<AuditRecord>

    suspend fun count(): Long

    companion object {
        const val DEFAULT_TAIL = 100
        const val DEFAULT_PAGE = 500
    }
}
