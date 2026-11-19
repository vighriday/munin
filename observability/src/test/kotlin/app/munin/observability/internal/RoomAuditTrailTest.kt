package app.munin.observability.internal

import app.munin.core.crypto.AppLockController
import app.munin.core.crypto.AppLockState
import app.munin.core.crypto.VaultGate
import app.munin.core.crypto.VaultLockedException
import app.munin.core.crypto.VaultRecovery
import app.munin.core.database.dao.AuditDao
import app.munin.core.database.entity.AuditEntity
import app.munin.observability.model.AuditRecord
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.observability.model.Severity
import app.munin.observability.model.TelemetryKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

class RoomAuditTrailTest {
    private var locked = false
    private var throwOnInsert = false

    private val dao =
        object : AuditDao {
            val rows = mutableListOf<AuditEntity>()

            override suspend fun insert(record: AuditEntity): Long {
                if (throwOnInsert) throw IllegalStateException("open failed", VaultLockedException())
                rows += record
                return rows.size.toLong()
            }

            override suspend fun insertAll(records: List<AuditEntity>) {
                rows += records
            }

            override fun observeRecent(limit: Int): Flow<List<AuditEntity>> = emptyFlow()

            override suspend fun page(
                afterSeq: Long,
                limit: Int,
            ): List<AuditEntity> = emptyList()

            override suspend fun forSession(sessionId: String): List<AuditEntity> = emptyList()

            override suspend fun count(): Long = rows.size.toLong()

            override suspend fun purgeOlderThan(cutoffEpochMillis: Long): Int = 0
        }

    private val appLockState = AppLockState()
    private val gate =
        VaultGate(
            deviceLock = { locked },
            unlockEvents = { emptyFlow() },
            appLock = AppLockController(state = appLockState, policy = { false }),
            appLockState = appLockState,
            recovery = VaultRecovery(),
        )
    private val trail = RoomAuditTrail(dao, gate)

    private fun record(label: String) =
        AuditRecord(
            seq = 0,
            at = Instant.EPOCH,
            kind = TelemetryKind.LIFECYCLE,
            component = ComponentType.WORKER,
            label = label,
            state = HealthState.HEALTHY,
            severity = Severity.INFO,
            message = null,
            sessionId = null,
            correlationId = null,
            attributes = emptyMap(),
        )

    private fun labels() = dao.rows.map { it.label }

    @Test
    fun `writes straight through while the vault can open`() =
        runTest {
            trail.record(record("a"))

            assertThat(labels()).containsExactly("a")
        }

    @Test
    fun `buffers while the vault cannot open and flushes in order when it can`() =
        runTest {
            locked = true
            trail.record(record("a"))
            trail.record(record("b"))
            assertThat(dao.rows).isEmpty()

            locked = false
            trail.record(record("c"))

            assertThat(labels()).containsExactly("a", "b", "c").inOrder()
        }

    @Test
    fun `keeps the record when the vault locks between the check and the write`() =
        runTest {
            throwOnInsert = true
            trail.record(record("a"))
            assertThat(dao.rows).isEmpty()

            throwOnInsert = false
            trail.record(record("b"))

            assertThat(labels()).containsExactly("a", "b").inOrder()
        }

    @Test
    fun `drops the oldest beyond the cap`() =
        runTest {
            locked = true
            repeat(RoomAuditTrail.MAX_PENDING + 2) { trail.record(record("r$it")) }

            locked = false
            trail.record(record("last"))

            assertThat(dao.rows).hasSize(RoomAuditTrail.MAX_PENDING + 1)
            assertThat(labels().first()).isEqualTo("r2")
            assertThat(labels().last()).isEqualTo("last")
        }
}
