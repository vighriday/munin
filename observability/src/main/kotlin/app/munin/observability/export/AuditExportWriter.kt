package app.munin.observability.export

import app.munin.core.common.DispatcherProvider
import app.munin.observability.AuditTrail
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/**
 * Writes the whole persisted audit trail to a JSON file on disk — the "pull the receipt" exit
 * for the audit trail. Deliberately framework-free: it takes a
 * plain target directory and works in `java.io.File`, so it is fully JVM-testable with a temp dir
 * and carries no Android dependency. The caller (an Android surface) supplies the app's private
 * files dir and then shares the returned file.
 *
 * A single **stable** file (`munin-audit.json`) is always (over)written so an `adb`/`run-as`
 * pull has a fixed path, and a **timestamped snapshot** is written alongside it so successive
 * exports don't clobber earlier receipts. Both hold the same content.
 */
class AuditExportWriter
    @Inject
    constructor(
        private val auditTrail: AuditTrail,
        private val dispatchers: DispatcherProvider,
    ) {
        /**
         * Serialize the full audit trail and write it under [dir]. Returns the timestamped snapshot
         * file (the one worth sharing); the stable [STABLE_NAME] copy is written next to it for adb.
         *
         * @param dir target directory (e.g. `context.filesDir/audit`); created if absent.
         * @param stampMs a stamp for the snapshot filename (the caller passes the wall clock — this
         *   class stays clock-free so it is deterministic under test).
         */
        suspend fun write(
            dir: File,
            stampMs: Long,
        ): Result =
            // toJson (StringBuilder over all records with char-by-char escaping) + two writeText calls
            // are blocking CPU + file I/O. The UI launched this on rememberCoroutineScope (Main), so
            // without a dispatcher hop a large trail froze the UI / ANR'd. Run off-main.
            withContext(dispatchers.io) {
                val records = auditTrail.export()
                val json = AuditJsonExporter.toJson(records)
                dir.mkdirs()

                val stable = File(dir, STABLE_NAME)
                stable.writeText(json)

                val snapshot = File(dir, "munin-audit-$stampMs.json")
                snapshot.writeText(json)

                Result(
                    snapshot = snapshot,
                    stable = stable,
                    recordCount = records.size,
                    // Encoded byte size, not UTF-16 char count — non-ASCII would otherwise misreport
                    // (the God View receipt must not lie about how much it wrote).
                    bytes = json.toByteArray(Charsets.UTF_8).size,
                )
            }

        /** What was written: the file to share, the fixed-path copy for adb, and how much. */
        data class Result(
            val snapshot: File,
            val stable: File,
            val recordCount: Int,
            val bytes: Int,
        )

        companion object {
            /** Fixed filename so `adb exec-out run-as app.munin cat files/audit/<this>` always works. */
            const val STABLE_NAME = "munin-audit.json"
        }
    }
