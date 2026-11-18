package app.munin.recorder.diagnostic

import android.content.Context
import app.munin.core.common.MuninLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Writes a redacted [DiagnosticDump] to `filesDir/diagnostic/<pkg>-<stamp>.json`. This is the ONLY
 * place a dump is persisted — never the Vault, never Consumed, never the telemetry bus. Best-effort:
 * a write failure is logged and dropped so it can never disturb capture. Because [DiagnosticDump]
 * holds no raw text, nothing here can leak a message body.
 */
@Singleton
class DiagnosticSink
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val logger: MuninLogger,
    ) {
        private val dir: File by lazy { File(context.filesDir, DIR_NAME) }

        fun write(dump: DiagnosticDump) {
            try {
                dir.mkdirs()
                val safePkg = dump.packageName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                File(dir, "$safePkg-${dump.capturedAtMs}.json").writeText(DiagnosticJsonExporter.toJson(dump))
                logger.i(TAG, "diagnostic dump written: ${dump.surfaceVerdict}, ${dump.nodeCount} nodes")
            } catch (e: Exception) {
                logger.e(TAG, "failed to write diagnostic dump", e)
            }
        }

        private companion object {
            const val DIR_NAME = "diagnostic"
            const val TAG = "DiagnosticSink"
        }
    }
