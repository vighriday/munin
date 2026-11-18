package app.munin.recorder.diagnostic

/**
 * One redacted snapshot of a window's node tree plus the gate's verdict on it. Written to a local
 * diagnostic file (never the Vault, never Consumed, never the telemetry bus) so a human can read the
 * PROVEN view-ids off a real Instagram/YouTube surface and tighten the surface gate to match reality.
 */
data class DiagnosticDump(
    val capturedAtMs: Long,
    val packageName: String,
    /** What [app.munin.recorder.SurfaceClassifier] returned for this real tree (name of the enum). */
    val surfaceVerdict: String,
    val nodeCount: Int,
    val nodes: List<RedactedNode>,
)

/**
 * Framework-free JSON serializer for a [DiagnosticDump] (mirrors the audit exporter's approach so it
 * is JVM-testable with no Android). Emits only structural fields — there is no code path here that
 * could serialize a raw text value, because [RedactedNode] doesn't hold one.
 */
object DiagnosticJsonExporter {
    fun toJson(dump: DiagnosticDump): String =
        buildString {
            append("{")
            append("\"capturedAtMs\":").append(dump.capturedAtMs).append(",")
            append("\"packageName\":").append(quote(dump.packageName)).append(",")
            append("\"surfaceVerdict\":").append(quote(dump.surfaceVerdict)).append(",")
            append("\"nodeCount\":").append(dump.nodeCount).append(",")
            append("\"nodes\":[")
            dump.nodes.forEachIndexed { i, n ->
                if (i > 0) append(",")
                append("{")
                append("\"viewId\":").append(quote(n.viewId)).append(",")
                append("\"className\":").append(quote(n.className)).append(",")
                append("\"depth\":").append(n.depth).append(",")
                append("\"childIndex\":").append(n.childIndex).append(",")
                append("\"textLen\":").append(n.textLen).append(",")
                append("\"textHash\":").append(quote(n.textHash)).append(",")
                append("\"descLen\":").append(n.descLen).append(",")
                append("\"descHash\":").append(quote(n.descHash)).append(",")
                append("\"visibleToUser\":").append(n.visibleToUser)
                append("}")
            }
            append("]}")
        }

    private fun quote(s: String?): String {
        if (s == null) return "null"
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(c)
            }
        }
        return sb.append("\"").toString()
    }
}
