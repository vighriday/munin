package app.munin.observability.diagnostics

import java.io.File
import java.time.Instant

/** One recorded crash, as read back from the on-device log. */
data class CrashRecord(
    val at: Instant,
    val threadName: String,
    val type: String,
    val message: String,
    val frames: List<String>,
)

/**
 * A bounded, on-device crash log. Munin has no network permission, so there is no crash
 * reporter and a field crash previously left **nothing anyone could ever see** — the user couldn't say
 * what happened and we couldn't ask them to send anything.
 *
 * Stores the last [maxRecords] crashes in app-private storage as plain text, newest first, overwriting
 * the oldest. Nothing is ever transmitted; the log is local, and `android:allowBackup="false"` keeps it
 * out of cloud backup too.
 *
 * **Content discipline:** only the exception type, a truncated message, and the top stack frames are
 * kept. Frames are code locations, which carry no user data. The message is capped at
 * [maxMessageChars] because an exception message is the one field that can echo captured text (e.g. a
 * caption in an IllegalArgumentException) — truncating bounds that exposure rather than trusting every
 * throw site. No memory content, transcripts, or vault data are ever written here.
 */
class CrashLog(
    private val file: File,
    private val maxRecords: Int = MAX_RECORDS,
    private val maxMessageChars: Int = MAX_MESSAGE_CHARS,
    private val maxFrames: Int = MAX_FRAMES,
) {
    /**
     * Append a crash, evicting the oldest beyond [maxRecords]. Never throws: this runs inside the
     * uncaught-exception handler, where a second failure would replace a useful crash with a confusing
     * one, and must not prevent the process from dying normally.
     */
    fun record(
        throwable: Throwable,
        threadName: String,
        now: Instant,
    ) {
        runCatching {
            val entry = format(throwable, threadName, now)
            val kept = readBlocks().take(maxRecords - 1)
            file.parentFile?.mkdirs()
            file.writeText((listOf(entry) + kept).joinToString(SEPARATOR))
        }
    }

    /** The recorded crashes, newest first. Returns empty when nothing has been recorded (or on any error). */
    fun recent(): List<CrashRecord> = runCatching { readBlocks().mapNotNull(::parse) }.getOrDefault(emptyList())

    /** Drop every recorded crash. */
    fun clear() {
        runCatching { file.delete() }
    }

    private fun readBlocks(): List<String> {
        if (!file.exists()) return emptyList()
        return file.readText().split(SEPARATOR).filter { it.isNotBlank() }
    }

    private fun format(
        throwable: Throwable,
        threadName: String,
        now: Instant,
    ): String {
        val message = (throwable.message ?: "").replace('\n', ' ').take(maxMessageChars)
        val frames =
            throwable.stackTrace.take(maxFrames).joinToString("\n") { f ->
                "$FRAME_PREFIX${f.className}.${f.methodName}:${f.lineNumber}"
            }
        // The cause's TYPE is the most useful part of a wrapped failure; its frames are usually the same
        // stack, so only the type + truncated message are kept.
        val cause =
            throwable.cause?.let { c ->
                "\n${CAUSE_PREFIX}${c::class.java.name}: ${(c.message ?: "").replace('\n', ' ').take(maxMessageChars)}"
            } ?: ""
        return buildString {
            append("$AT_PREFIX$now\n")
            append("$THREAD_PREFIX$threadName\n")
            append("$TYPE_PREFIX${throwable::class.java.name}\n")
            append("$MESSAGE_PREFIX$message")
            append(cause)
            if (frames.isNotEmpty()) append("\n$frames")
        }
    }

    private fun parse(block: String): CrashRecord? {
        val lines = block.trim().lines()
        val at = lines.firstOrNull { it.startsWith(AT_PREFIX) }?.removePrefix(AT_PREFIX) ?: return null
        val instant = runCatching { Instant.parse(at) }.getOrNull() ?: return null
        return CrashRecord(
            at = instant,
            threadName = lines.firstOrNull { it.startsWith(THREAD_PREFIX) }?.removePrefix(THREAD_PREFIX).orEmpty(),
            type = lines.firstOrNull { it.startsWith(TYPE_PREFIX) }?.removePrefix(TYPE_PREFIX).orEmpty(),
            message = lines.firstOrNull { it.startsWith(MESSAGE_PREFIX) }?.removePrefix(MESSAGE_PREFIX).orEmpty(),
            frames = lines.filter { it.startsWith(FRAME_PREFIX) }.map { it.removePrefix(FRAME_PREFIX) },
        )
    }

    private companion object {
        const val MAX_RECORDS = 20
        const val MAX_MESSAGE_CHARS = 300
        const val MAX_FRAMES = 25
        const val SEPARATOR = "\n===MUNIN-CRASH===\n"
        const val AT_PREFIX = "at="
        const val THREAD_PREFIX = "thread="
        const val TYPE_PREFIX = "type="
        const val MESSAGE_PREFIX = "message="
        const val CAUSE_PREFIX = "cause="
        const val FRAME_PREFIX = "  at "
    }
}
