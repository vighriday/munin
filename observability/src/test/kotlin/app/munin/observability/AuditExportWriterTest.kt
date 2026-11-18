package app.munin.observability

import app.munin.observability.export.AuditExportWriter
import app.munin.observability.export.AuditJsonExporter
import app.munin.observability.model.AuditRecord
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.observability.model.Severity
import app.munin.observability.model.TelemetryKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class AuditExportWriterTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun rec(seq: Long) =
        AuditRecord(
            seq = seq,
            at = Instant.parse("2026-07-06T12:00:00Z"),
            kind = TelemetryKind.DATA,
            component = ComponentType.SEGMENTER,
            label = "watchspan",
            state = HealthState.HEALTHY,
            severity = Severity.INFO,
            message = "reel $seq",
            sessionId = "sess-1",
            correlationId = null,
            attributes = emptyMap(),
        )

    private val dispatchers =
        object : app.munin.core.common.DispatcherProvider {
            override val io = kotlinx.coroutines.Dispatchers.Unconfined
            override val default = kotlinx.coroutines.Dispatchers.Unconfined
            override val main = kotlinx.coroutines.Dispatchers.Unconfined
        }

    private fun writer(records: List<AuditRecord>) = AuditExportWriter(FakeTrail(records), dispatchers)

    /** Minimal [AuditTrail] whose `export()` returns a fixed list; other methods unused here. */
    private class FakeTrail(private val records: List<AuditRecord>) : AuditTrail {
        override suspend fun record(record: AuditRecord) = Unit

        override fun observeRecent(limit: Int): Flow<List<AuditRecord>> = flowOf(records)

        override suspend fun export(pageSize: Int): List<AuditRecord> = records

        override suspend fun exportSession(sessionId: String): List<AuditRecord> = records

        override suspend fun count(): Long = records.size.toLong()
    }

    @Test
    fun `writes both a stable file and a timestamped snapshot with identical json`() =
        runBlocking {
            val records = listOf(rec(1), rec(2), rec(3))
            val writer = writer(records)
            val dir = File(tmp.root, "audit")

            val result = writer.write(dir, stampMs = 1_720_000_000_000L)

            val expected = AuditJsonExporter.toJson(records)
            assertEquals(AuditExportWriter.STABLE_NAME, result.stable.name)
            assertEquals("munin-audit-1720000000000.json", result.snapshot.name)
            assertEquals(expected, result.stable.readText())
            assertEquals(expected, result.snapshot.readText())
            assertEquals(3, result.recordCount)
            assertEquals(expected.length, result.bytes)
        }

    @Test
    fun `creates the target directory if it does not exist`() =
        runBlocking {
            val writer = writer(listOf(rec(1)))
            val dir = File(tmp.root, "nested/audit")
            assertTrue(!dir.exists())

            val result = writer.write(dir, stampMs = 1L)

            assertTrue(dir.isDirectory)
            assertTrue(result.snapshot.exists())
        }

    @Test
    fun `re-export overwrites the stable file but keeps distinct snapshots`() =
        runBlocking {
            val dir = File(tmp.root, "audit")
            val first = writer(listOf(rec(1))).write(dir, stampMs = 100L)
            val second = writer(listOf(rec(1), rec(2))).write(dir, stampMs = 200L)

            // Stable path is fixed and now holds the newest content.
            assertEquals(first.stable.path, second.stable.path)
            assertEquals(second.snapshot.readText(), second.stable.readText())
            // Both snapshots survive (different stamps) — earlier receipts are not clobbered.
            assertTrue(first.snapshot.exists())
            assertTrue(second.snapshot.exists())
            assertTrue(first.snapshot.path != second.snapshot.path)
        }

    @Test
    fun `empty trail still writes a valid empty json array`() =
        runBlocking {
            val writer = writer(emptyList())
            val dir = File(tmp.root, "audit")

            val result = writer.write(dir, stampMs = 1L)

            assertEquals("[\n]", result.stable.readText())
            assertEquals(0, result.recordCount)
        }
}
