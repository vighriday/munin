package app.munin.observability

import app.munin.observability.audit.toEntity
import app.munin.observability.audit.toRecord
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.observability.model.Severity
import app.munin.observability.model.TelemetryEvent
import app.munin.observability.model.TelemetryKind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class AuditMapperTest {
    @Test
    fun `event to entity to record preserves fields and attributes`() {
        val event =
            TelemetryEvent(
                at = Instant.parse("2026-07-06T09:30:00Z"),
                kind = TelemetryKind.STAGE,
                component = ComponentType.EXTRACTOR_STAGE,
                label = "ocr",
                state = HealthState.DEGRADED,
                severity = Severity.WARN,
                message = "low confidence",
                sessionId = "s-9",
                correlationId = "mem-42",
                attributes = mapOf("confidence" to "0.41", "modality" to "OCR"),
            )
        // Room would assign seq; entity built here carries seq = 0, so pin it for the round-trip check.
        val entity = event.toEntity().copy(seq = 7)
        val record = entity.toRecord()

        assertEquals(7L, record.seq)
        assertEquals(event.at.toEpochMilli(), record.at.toEpochMilli())
        assertEquals(TelemetryKind.STAGE, record.kind)
        assertEquals(ComponentType.EXTRACTOR_STAGE, record.component)
        assertEquals("ocr", record.label)
        assertEquals(HealthState.DEGRADED, record.state)
        assertEquals(Severity.WARN, record.severity)
        assertEquals("low confidence", record.message)
        assertEquals("s-9", record.sessionId)
        assertEquals("mem-42", record.correlationId)
        assertEquals("0.41", record.attributes["confidence"])
        assertEquals("OCR", record.attributes["modality"])
    }

    @Test
    fun `unknown enum names decode to safe defaults instead of throwing`() {
        val entity =
            app.munin.core.database.entity.AuditEntity(
                seq = 1,
                occurredAt = 0,
                kind = "NOT_A_KIND",
                component = "NOT_A_COMPONENT",
                label = "x",
                state = "NOT_A_STATE",
                severity = "NOT_A_SEVERITY",
                message = null,
                sessionId = null,
                correlationId = null,
                attributes = "",
            )
        val record = entity.toRecord()
        assertEquals(TelemetryKind.LIFECYCLE, record.kind)
        assertEquals(ComponentType.WORKER, record.component)
        assertEquals(HealthState.UNKNOWN, record.state)
        assertEquals(Severity.INFO, record.severity)
    }
}
