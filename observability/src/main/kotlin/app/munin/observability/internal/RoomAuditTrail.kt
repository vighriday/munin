package app.munin.observability.internal

import app.munin.core.crypto.VaultGate
import app.munin.core.crypto.isVaultUnavailable
import app.munin.core.database.dao.AuditDao
import app.munin.observability.AuditTrail
import app.munin.observability.audit.toEntity
import app.munin.observability.audit.toRecord
import app.munin.observability.model.AuditRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

/**
 * Room-backed [AuditTrail]. Insert-only; reads map entities back to domain records.
 *
 * Telemetry starts flowing the moment the process starts, which can be while the phone is locked or
 * app-locked, when the vault can't open. Records arriving then wait in a bounded in-memory queue and
 * are written, in order, by the first record that arrives once [VaultGate] says the vault can open.
 * Past [MAX_PENDING] the oldest waiting record is dropped: a capped gap in a debugging trail is better
 * than unbounded memory in a process the system may keep alive while locked.
 */
internal class RoomAuditTrail
    @Inject
    constructor(
        private val dao: AuditDao,
        private val vaultGate: VaultGate,
    ) : AuditTrail {
        private val mutex = Mutex()
        private val pending = ArrayDeque<AuditRecord>()

        override suspend fun record(record: AuditRecord) {
            mutex.withLock {
                if (!vaultGate.isOpenable()) {
                    hold(record)
                    return
                }
                try {
                    while (pending.isNotEmpty()) {
                        dao.insert(pending.first().toEntity())
                        pending.removeFirst()
                    }
                    dao.insert(record.toEntity())
                } catch (e: Exception) {
                    // Locked between the check and the write: keep the record for the next flush.
                    if (!e.isVaultUnavailable()) throw e
                    hold(record)
                }
            }
        }

        private fun hold(record: AuditRecord) {
            if (pending.size >= MAX_PENDING) pending.removeFirst()
            pending.addLast(record)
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

        internal companion object {
            const val MAX_PENDING = 256
        }
    }
