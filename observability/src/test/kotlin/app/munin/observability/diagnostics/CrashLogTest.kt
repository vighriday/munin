package app.munin.observability.diagnostics

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class CrashLogTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun log(
        maxRecords: Int = 20,
        maxMessageChars: Int = 300,
    ) = CrashLog(File(tmp.root, "diagnostics/crash.log"), maxRecords = maxRecords, maxMessageChars = maxMessageChars)

    private val now = Instant.parse("2026-08-14T10:15:30Z")

    @Test
    fun `records and reads back a crash`() {
        val log = log()
        log.record(IllegalStateException("vault was closed"), "main", now)

        val records = log.recent()
        assertThat(records).hasSize(1)
        with(records.single()) {
            assertThat(at).isEqualTo(now)
            assertThat(threadName).isEqualTo("main")
            assertThat(type).isEqualTo("java.lang.IllegalStateException")
            assertThat(message).isEqualTo("vault was closed")
            assertThat(frames).isNotEmpty()
        }
    }

    @Test
    fun `empty when nothing has been recorded`() {
        assertThat(log().recent()).isEmpty()
    }

    @Test
    fun `newest crash is first`() {
        val log = log()
        log.record(IllegalStateException("first"), "main", now)
        log.record(IllegalArgumentException("second"), "worker", now.plusSeconds(60))

        val records = log.recent()
        assertThat(records).hasSize(2)
        assertThat(records[0].message).isEqualTo("second")
        assertThat(records[1].message).isEqualTo("first")
    }

    @Test
    fun `the ring buffer evicts the oldest beyond the cap`() {
        val log = log(maxRecords = 3)
        repeat(5) { i -> log.record(IllegalStateException("crash-$i"), "main", now.plusSeconds(i.toLong())) }

        val records = log.recent()
        assertThat(records).hasSize(3)
        // Newest three survive; the first two are gone — the log cannot grow without bound.
        assertThat(records.map { it.message }).containsExactly("crash-4", "crash-3", "crash-2").inOrder()
    }

    @Test
    fun `a long message is truncated so a throw site cannot dump captured text`() {
        val log = log(maxMessageChars = 20)
        log.record(IllegalStateException("x".repeat(500)), "main", now)

        assertThat(log.recent().single().message).hasLength(20)
    }

    @Test
    fun `a newline in the message cannot forge extra fields`() {
        val log = log()
        // A message containing our own field markers must not be parsed as separate records/fields.
        log.record(IllegalStateException("bad\nat=1999-01-01T00:00:00Z\nthread=forged"), "main", now)

        val records = log.recent()
        assertThat(records).hasSize(1)
        assertThat(records.single().at).isEqualTo(now)
        assertThat(records.single().threadName).isEqualTo("main")
    }

    @Test
    fun `recording never throws even when the path is unwritable`() {
        // The handler runs while the process is already dying; a logging failure must not mask the crash.
        val unwritable = CrashLog(File(tmp.newFile("not-a-dir"), "child/crash.log"))
        unwritable.record(IllegalStateException("boom"), "main", now)
        assertThat(unwritable.recent()).isEmpty()
    }

    @Test
    fun `clear drops every record`() {
        val log = log()
        log.record(IllegalStateException("boom"), "main", now)
        log.clear()
        assertThat(log.recent()).isEmpty()
    }
}
