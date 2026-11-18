package app.munin.recorder.diagnostic

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The whole safety case for diagnostic capture mode: a redacted node — and the JSON it serializes to
 * — carries the STRUCTURE (view-id, class, position) but never the raw text. These tests assert that
 * a private message body cannot survive redaction, which is what makes the gate-bypassing dump safe.
 */
class RedactionTest {
    private val secret = "friendone: see you at the gym at 7pm"

    @Test
    fun `redaction keeps structure but drops the raw text`() {
        val node =
            Redaction.node(
                viewId = "com.instagram.android:id/message_text",
                className = "android.widget.TextView",
                depth = 7,
                childIndex = 2,
                text = secret,
                desc = null,
            )
        assertThat(node.viewId).isEqualTo("com.instagram.android:id/message_text")
        assertThat(node.textLen).isEqualTo(secret.length)
        assertThat(node.textHash).isNotNull()
        assertThat(node.textHash!!.length).isEqualTo(8)
        // The raw text appears NOWHERE on the node.
        assertThat(node.toString()).doesNotContain("see you")
        assertThat(node.toString()).doesNotContain("friendone")
    }

    @Test
    fun `serialized dump never contains the raw text`() {
        val dump =
            DiagnosticDump(
                capturedAtMs = 1_000L,
                packageName = "com.instagram.android",
                surfaceVerdict = "DENIED_CHAT",
                nodeCount = 2,
                nodes =
                    listOf(
                        Redaction.node(
                            "com.instagram.android:id/direct_thread_toolbar",
                            "FrameLayout",
                            0,
                            0,
                            null,
                            null,
                        ),
                        Redaction.node("com.instagram.android:id/message_text", "TextView", 3, 1, secret, secret),
                    ),
            )
        val json = DiagnosticJsonExporter.toJson(dump)
        assertThat(json).doesNotContain("see you")
        assertThat(json).doesNotContain("friendone")
        assertThat(json).doesNotContain("7pm")
        // ...but the proven structure IS there for a human to read.
        assertThat(json).contains("direct_thread_toolbar")
        assertThat(json).contains("DENIED_CHAT")
        assertThat(json).contains("\"textLen\":${secret.length}")
    }

    @Test
    fun `blank text yields a null hash and zero length`() {
        val node = Redaction.node("id/x", "View", 0, 0, text = "", desc = null)
        assertThat(node.textHash).isNull()
        assertThat(node.textLen).isEqualTo(0)
    }

    @Test
    fun `the same text hashes stably (nodes are comparable across dumps)`() {
        val a = Redaction.node("id/x", "View", 0, 0, "hello world", null)
        val b = Redaction.node("id/y", "View", 1, 0, "hello world", null)
        assertThat(a.textHash).isEqualTo(b.textHash)
    }
}
