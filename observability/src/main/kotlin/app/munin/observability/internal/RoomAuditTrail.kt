package app.munin.observability.internal

import app.munin.core.database.dao.AuditDao
import app.munin.observability.AuditTrail
import app.munin.observability.audit.toEntity
import app.munin.observability.audit.toRecord
import app.munin.observability.model.AuditRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Room-backed [AuditTrail]. Insert-only; reads map entities back to domain records. */
internal class RoomAuditTrail
    @Inject
    constructor(
        private val dao: AuditDao,
    ) : AuditTrail {
        override suspend fun record(record: AuditRecord) {
            dao.insert(record.toEntity())
        }

        override fun observeRecent(limit: Int): Flow<List<AuditRecord>> =
            dao.observeRecent(limit).map { rows -> rows.map { it.toRecord() } }

        override suspend fun export(pageSize: Int): List<AuditRecord> {
            val all = mutableListOf<AuditRecord>()
            var after = 0L
            var page = dao.page(after, pageSize)
            while (page.isNotEmpty()) {
                page.forEach { all += it.toRecord() }
                after = page.last().seq
                // A short page means we've drained the table; stop paging.
                page = if (page.size < pageSize) emptyList() else dao.page(after, pageSize)
            }
            return all
        }

        override suspend fun exportSession(sessionId: String): List<AuditRecord> =
            dao.forSession(sessionId).map { it.toRecord() }

        override suspend fun count(): Long = dao.count()
    }
