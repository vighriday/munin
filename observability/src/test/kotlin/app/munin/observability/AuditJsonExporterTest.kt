package app.munin.observability

import app.munin.observability.export.AuditJsonExporter
import app.munin.observability.model.AuditRecord
import app.munin.observability.model.ComponentType
import app.munin.observability.model.HealthState
import app.munin.observability.model.Severity
import app.munin.observability.model.TelemetryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AuditJsonExporterTest {
    private fun rec(
        seq: Long,
        message: String? = null,
        attributes: Map<String, String> = emptyMap(),
    ) = AuditRecord(
        seq = seq,
        at = Instant.parse("2026-07-06T12:00:00Z"),
        kind = TelemetryKind.DATA,
        component = ComponentType.SEGMENTER,
        label = "watchspan",
        state = HealthState.HEALTHY,
        severity = Severity.INFO,
        message = message,
        sessionId = "sess-1",
        correlationId = null,
        attributes = attributes,
    )

    @Test
    fun `empty list is an empty json array`() {
        assertEquals("[\n]", AuditJsonExporter.toJson(emptyList()))
    }

    @Test
    fun `single record has no trailing comma and closes the array`() {
        val json = AuditJsonExporter.toJson(listOf(rec(1)))
        assertTrue(json.startsWith("[\n"))
        assertTrue(json.trimEnd().endsWith("]"))
        assertTrue(json.contains("\"seq\": 1"))
        assertTrue(json.contains("\"component\": \"SEGMENTER\""))
        // message null renders as JSON null, not a quoted string.
        assertTrue(json.contains("\"message\": null"))
    }

    @Test
    fun `multiple records are comma-separated between objects only`() {
        val json = AuditJsonExporter.toJson(listOf(rec(1), rec(2)))
        // Exactly one object separator for two records.
        assertEquals(1, json.split("},\n").size - 1)
    }

    @Test
    fun `special characters in message are json-escaped`() {
        val json = AuditJsonExporter.toJson(listOf(rec(1, message = "line1\nline2 \"quoted\" \\ tab\there")))
        assertTrue(json.contains("\\n"))
        assertTrue(json.contains("\\\""))
        assertTrue(json.contains("\\\\"))
        assertTrue(json.contains("\\t"))
    }

    @Test
    fun `attributes render as a nested object`() {
        val json = AuditJsonExporter.toJson(listOf(rec(1, attributes = mapOf("fps" to "2"))))
        assertTrue(json.contains("\"attributes\": { \"fps\": \"2\" }"))
    }

    @Test
    fun `empty attributes render as empty object`() {
        val json = AuditJsonExporter.toJson(listOf(rec(1)))
        assertTrue(json.contains("\"attributes\": {}"))
    }

    @Test
    fun `behavioral attribute values are redacted from the export`() {
        // The audit export is a plaintext, user-shareable file — dwell/attention must NOT leak
        // (behavioral signals never leave the device unencrypted).
        val json =
            AuditJsonExporter.toJson(
                listOf(rec(1, attributes = mapOf("dwellMs" to "8123", "attention" to "0.91"))),
            )
        assertTrue(json.contains("redacted: behavioral signal"))
        assertTrue(!json.contains("8123"))
        assertTrue(!json.contains("0.91"))
        // The key is preserved (so the trail still shows a value was present) — only the value dies.
        assertTrue(json.contains("\"dwellMs\""))
    }

    @Test
    fun `coarse dwellBucket is NOT redacted (non-identifying, health-useful)`() {
        val json = AuditJsonExporter.toJson(listOf(rec(1, attributes = mapOf("dwellBucket" to "DEEP"))))
        assertTrue(json.contains("\"dwellBucket\": \"DEEP\""))
    }

    // ── Two real leaks found in review ──

    @Test
    fun `the loops attribute key is redacted (allowlist closes the denylist gap)`() {
        // The old denylist listed loop_count/loopcount but NOT 'loops', so the raw loop count leaked.
        // The allowlist fails closed: 'loops' is not a safe key, so its value is redacted.
        val json = AuditJsonExporter.toJson(listOf(rec(1, attributes = mapOf("loops" to "7"))))
        assertTrue("loops value must be redacted", !json.contains("\"loops\": \"7\""))
        assertTrue(json.contains("redacted: behavioral signal"))
    }

    @Test
    fun `an unknown future attribute key is redacted by default`() {
        // Allowlist = fail-closed: a new emitter can never silently leak a new behavioral signal.
        val json = AuditJsonExporter.toJson(listOf(rec(1, attributes = mapOf("newExitVelocity2" to "42"))))
        assertTrue(!json.contains("42"))
    }

    @Test
    fun `raw behavioral values embedded in the message are scrubbed`() {
        // The segmenter used to emit message='reel DEEP dwell=8123ms loops=4' — the exporter wrote the
        // message verbatim, leaking both values. The message scrubber must strip any <label>=<number>.
        val json =
            AuditJsonExporter.toJson(
                listOf(rec(1, message = "reel DEEP dwell=8123ms loops=4 attention=0.97")),
            )
        assertTrue("dwell value must not survive in message", !json.contains("8123"))
        assertTrue("loop value must not survive in message", !json.contains("loops=4"))
        assertTrue("attention value must not survive in message", !json.contains("0.97"))
        // The coarse bucket word is fine — it's not a numeric behavioral value.
        assertTrue(json.contains("DEEP"))
    }

    @Test
    fun `a bare unlabelled number in message prose is scrubbed by the backstop`() {
        // A value that slips into prose WITHOUT a label=number shape (e.g. a raw ms or epoch) is caught
        // by the >= 3-digit backstop, not the label=number rule.
        val json = AuditJsonExporter.toJson(listOf(rec(1, message = "watched for 8123 milliseconds")))
        assertTrue("bare number must not survive", !json.contains("8123"))
        assertTrue(json.contains("redacted: behavioral signal"))
        // Small counts (< 3 digits, e.g. an ordinal) are left alone — prose stays readable.
        val json2 = AuditJsonExporter.toJson(listOf(rec(1, message = "reel 7 of the session")))
        assertTrue(json2.contains("reel 7 of the session"))
    }

    @Test
    fun `no raw behavioral value survives anywhere in a realistic segmenter record`() {
        // The exact record shape DefaultSegmenter.report emits, post-fix. Nothing sensitive should
        // survive in ANY field — message or attributes.
        val json =
            AuditJsonExporter.toJson(
                listOf(
                    rec(
                        1,
                        message = "reel segmented (DEEP)",
                        attributes =
                            mapOf(
                                "sourceApp" to "INSTAGRAM_REELS",
                                "dwellMs" to "8123",
                                "loops" to "4",
                                "attention" to "0.97",
                                "bucket" to "DEEP",
                            ),
                    ),
                ),
            )
        assertTrue(!json.contains("8123"))
        assertTrue(!json.contains("0.97"))
        // Non-behavioral coarse keys still export.
        assertTrue(json.contains("\"sourceApp\": \"INSTAGRAM_REELS\""))
        assertTrue(json.contains("\"bucket\": \"DEEP\""))
    }

    @Test
    fun `routing attributes survive the export`() {
        val routing =
            mapOf(
                "task" to "CARD_EXTRACT",
                "route" to "PREFER_ON_DEVICE",
                "engine" to "NANO",
                "inferenceSource" to "ON_DEVICE",
                "reason" to "ON_DEVICE_PREFERRED",
            )

        val json = AuditJsonExporter.toJson(listOf(rec(1, attributes = routing)))

        routing.forEach { (key, value) -> assertTrue(json.contains("\"$key\": \"$value\"")) }
    }
}
