package app.munin.core.common

import android.util.Log
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The single logging façade. Munin is local-first: logs never leave the device,
 * and captured content (transcripts, on-screen text, captions) is **never** logged
 * — use [redact] for any free-text.
 */
interface MuninLogger {
    fun d(
        tag: String,
        message: String,
    )

    fun i(
        tag: String,
        message: String,
    )

    fun w(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    )

    fun e(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    )
}

@Singleton
class AndroidLogger
    @Inject
    constructor() : MuninLogger {
        override fun d(
            tag: String,
            message: String,
        ) {
            Log.d(tag, message)
        }

        override fun i(
            tag: String,
            message: String,
        ) {
            Log.i(tag, message)
        }

        override fun w(
            tag: String,
            message: String,
            throwable: Throwable?,
        ) {
            Log.w(tag, message, throwable)
        }

        override fun e(
            tag: String,
            message: String,
            throwable: Throwable?,
        ) {
            Log.e(tag, message, throwable)
        }
    }

/**
 * Replaces sensitive free-text with a length-only placeholder so it can be safely
 * referenced in logs without leaking captured content.
 */
fun redact(content: String?): String = if (content.isNullOrEmpty()) "∅" else "⟨${content.length} chars redacted⟩"
