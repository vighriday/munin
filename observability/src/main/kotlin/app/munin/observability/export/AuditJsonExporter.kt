package app.munin.observability.export

import app.munin.observability.model.AuditRecord

/**
 * Serializes audit records to a JSON array by hand — no serialization dependency, so
 * `:observability` stays light and the export format is fully under our control.
 * Strings are JSON-escaped
 * per RFC 8259; attributes render as a nested object. Output is pretty-printed for the
 * human reading the trail.
 */
object AuditJsonExporter {
    fun toJson(records: List<AuditRecord>): String {
        val sb = StringBuilder()
        sb.append("[\n")
        records.forEachIndexed { index, r ->
            sb.append("  {\n")
            sb.appendField("seq", r.seq.toString(), raw = true)
            sb.appendField("at", r.at.toString())
            sb.appendField("kind", r.kind.name)
            sb.appendField("component", r.component.name)
            sb.appendField("label", r.label)
            sb.appendField("state", r.state.name)
            sb.appendField("severity", r.severity.name)
            sb.appendField("message", scrubMessage(r.message))
            sb.appendField("sessionId", r.sessionId)
            sb.appendField("correlationId", r.correlationId)
            sb.append("    \"attributes\": ")
            sb.append(attributesJson(r.attributes))
            sb.append("\n")
            sb.append(if (index == records.lastIndex) "  }\n" else "  },\n")
        }
        sb.append("]")
        return sb.toString()
    }

    /**
     * ALLOWLIST of attribute keys that are safe to export in the plaintext, user-shareable audit file.
     *
     * The audit export leaves the device unencrypted (system share-sheet), and Munin forbids any
     * raw behavioral/psychological signal (dwell time, attention score, loop counts, exit velocity) from
     * doing so. The previous implementation used a *denylist*, which is unsound: it silently missed the
     * `loops` key (it only listed `loop_count`/`loopcount`) and leaked the raw loop count.
     *
     * An allowlist fails closed: a NEW attribute key defaults to redacted, so a future emitter can never
     * silently leak a new signal. Only coarse, non-identifying, health-useful keys pass through. Every
     * other value (numeric or not) is redacted regardless of what emitted it.
     */
    private val SAFE_KEYS =
        setOf(
            "sourceapp", "app", "bucket", "dwellbucket", "fps", "events", "component",
            "adapter", "adapterversion", "grants", "state", "health", "surface",
            "lastdenied", "deniedsurfaces", "count", "reason", "kind",
            "task", "route", "engine", "inferencesource",
        )

    private fun attributesJson(attributes: Map<String, String>): String {
        if (attributes.isEmpty()) return "{}"
        val body =
            attributes.entries.joinToString(", ") { (k, v) ->
                val safe = if (k.lowercase() in SAFE_KEYS) v else REDACTED
                "${quote(k)}: ${quote(safe)}"
            }
        return "{ $body }"
    }

    /**
     * Scrub numeric behavioral fragments out of a free-text message before export.
     *
     * A message is human PROSE, so — unlike the attribute keys, which use a fail-closed allowlist
     * (`SAFE_KEYS`) — a pure allowlist is not expressible here. The TRUE guarantee is upstream: emitters
     * put only coarse buckets in their messages (the segmenter emits `dwell bucket`, never a raw ms).
     * This scrub is a defense-in-depth BACKSTOP for anything that slips a raw value into prose anyway,
     * and it is deliberately over-broad: it strips both `<label>=<number>`
     * fragments AND any standalone run of >= 3 digits (a raw dwell-ms / epoch / count leaking without a
     * label). It cannot catch a spelled-out value ("eight thousand ms") — that residual is why the
     * emitter-side coarse-bucket rule, not this regex, is the real guarantee.
     */
    private fun scrubMessage(message: String?): String? {
        message ?: return null
        val labelled = BEHAVIORAL_FRAGMENT.replace(message) { "${it.groupValues[1]}=$REDACTED" }
        // Backstop: any remaining bare 3+-digit run is a plausible unlabelled behavioral/timestamp value.
        return BARE_NUMBER.replace(labelled) { REDACTED }
    }

    /** `<word>=<number><optional unit>` — the shape a leaked behavioral value takes in prose. */
    private val BEHAVIORAL_FRAGMENT = Regex("""\b([A-Za-z_]+)=(-?\d+(?:\.\d+)?[a-zA-Z%]*)""")

    /** A bare run of 3+ digits (optionally decimal/unit) — an unlabelled raw value slipping into prose. */
    private val BARE_NUMBER = Regex("""\b\d{3,}(?:\.\d+)?[a-zA-Z%]*""")

    private const val REDACTED = "⟨redacted: behavioral signal⟩"

    private fun StringBuilder.appendField(
        name: String,
        value: String?,
        raw: Boolean = false,
    ) {
        append("    ")
        append(quote(name))
        append(": ")
        when {
            value == null -> append("null")
            raw -> append(value)
            else -> append(quote(value))
        }
        append(",\n")
    }

    /** JSON-escape a string (RFC 8259), comparing by code point so no literal control chars live in source. */
    private fun quote(s: String): String {
        val sb = StringBuilder(s.length + 2)
        sb.append('"')
        for (c in s) {
            when (c.code) {
                '"'.code -> sb.append("\\\"")
                '\\'.code -> sb.append("\\\\")
                0x08 -> sb.append("\\b")
                0x09 -> sb.append("\\t")
                0x0A -> sb.append("\\n")
                0x0C -> sb.append("\\f")
                0x0D -> sb.append("\\r")
                else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
