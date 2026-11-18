package app.munin.vault.internal.backup

import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.PersistedProvenance

/** Raised when a decoded backup body isn't in a form this build understands. */
class BackupFormatException(message: String) : Exception(message)

/**
 * Serializes Memory Objects to and from the backup body that goes inside the encrypted archive
 * Operates on [MemoryObjectEntity] — the canonical FLAT persistence shape — rather
 * than the domain object, so per-field provenance survives a backup/restore round trip exactly as
 * stored. Restoring a memory that then lies about where its summary came from would defeat the
 * under-claim discipline the whole vault is built on.
 *
 * **Format** — a magic+version line, a column-name header, then one escaped, tab-separated record per
 * memory:
 * ```
 * MUNIN-MEMORY-BACKUP	1
 * id	content_fingerprint	watch_count	…
 * 018f…	a91c…	3	…
 * ```
 * Records are addressed **by column name, not position**, which is what makes the format survive schema
 * drift in both directions: a column this build doesn't know is ignored, and a column a newer backup
 * omits decodes as absent. A positional format would silently shift every field.
 *
 * Values are escaped (`\` `\t` `\n` `\r`) and NULL is the sentinel `\N`. Escaping backslash first is
 * what keeps a literal `\N` value (which encodes to `\\N`) distinct from a real null.
 *
 * Written by hand, mirroring [app.munin.observability.export.AuditJsonExporter]: the project carries
 * no serialization dependency, and a backup format is exactly the thing that should stay fully under
 * our control and pinned by tests.
 */
internal object MemoryBackupCodec {
    private const val MAGIC = "MUNIN-MEMORY-BACKUP"
    private const val VERSION = 1
    private const val NULL = "\\N"
    private const val SEP = '\t'

    /** One persisted column: its name, how to read it, and how to place it back on rebuild. */
    private class Column(val name: String, val get: (MemoryObjectEntity) -> String?)

    private fun provColumns(
        prefix: String,
        get: (MemoryObjectEntity) -> PersistedProvenance,
    ): List<Column> =
        listOf(
            Column("${prefix}modality") { get(it).modality },
            Column("${prefix}model_id") { get(it).modelId },
            Column("${prefix}runner_tier") { get(it).runnerTier },
            Column("${prefix}extractor_version") { get(it).extractorVersion },
            Column("${prefix}confidence") { get(it).confidence?.toString() },
            Column("${prefix}signal_state") { get(it).signalState },
            Column("${prefix}captured_at") { get(it).capturedAt?.toString() },
        )

    private val COLUMNS: List<Column> =
        listOf(
            Column("id") { it.id },
            Column("content_fingerprint") { it.contentFingerprint },
            Column("watch_count") { it.watchCount.toString() },
            Column("source_app") { it.sourceApp },
            Column("captured_at") { it.capturedAt.toString() },
            Column("observation_mode") { it.observationMode },
            Column("session_id") { it.sessionId },
            Column("creator_id") { it.creatorId },
            Column("creator_handle") { it.creatorHandle },
            Column("summary") { it.summary },
            Column("transcript") { it.transcript },
            Column("on_screen_text") { it.onScreenText },
            Column("topic") { it.topic },
            Column("extraction_kind") { it.extractionKind },
            Column("sensitivity_category") { it.sensitivityCategory },
            Column("media_blob_id") { it.mediaBlobId },
            Column("media_mime") { it.mediaMime },
            Column("media_size") { it.mediaSize?.toString() },
            Column("media_duration_ms") { it.mediaDurationMs?.toString() },
            Column("created_at") { it.createdAt.toString() },
            Column("updated_at") { it.updatedAt.toString() },
        ) +
            provColumns("summary_prov_") { it.summaryProvenance } +
            provColumns("transcript_prov_") { it.transcriptProvenance } +
            provColumns("on_screen_text_prov_") { it.onScreenTextProvenance } +
            provColumns("topic_prov_") { it.topicProvenance }

    fun encode(memories: List<MemoryObjectEntity>): String =
        buildString {
            append(MAGIC).append(SEP).append(VERSION).append('\n')
            append(COLUMNS.joinToString(SEP.toString()) { it.name }).append('\n')
            memories.forEach { memory ->
                append(COLUMNS.joinToString(SEP.toString()) { escape(it.get(memory)) }).append('\n')
            }
        }

    fun decode(text: String): List<MemoryObjectEntity> {
        val lines = text.split('\n').filter { it.isNotEmpty() }
        if (lines.size < 2) throw BackupFormatException("backup body is empty or truncated")

        val head = lines[0].split(SEP)
        if (head.getOrNull(0) != MAGIC) throw BackupFormatException("not a Munin memory backup")
        val version = head.getOrNull(1)?.toIntOrNull() ?: throw BackupFormatException("missing backup version")
        if (version > VERSION) {
            throw BackupFormatException("this backup was written by a newer version of Munin ($version)")
        }

        val header = lines[1].split(SEP)
        return lines.drop(2).map { line ->
            val values = line.split(SEP)
            // Name-addressed: position in THIS file is irrelevant to position in our column list.
            val row = header.indices.associate { i -> header[i] to unescape(values.getOrNull(i)) }
            rebuild(row)
        }
    }

    private fun rebuild(row: Map<String, String?>): MemoryObjectEntity =
        MemoryObjectEntity(
            id = row["id"] ?: throw BackupFormatException("a backup record is missing its id"),
            contentFingerprint = row["content_fingerprint"],
            watchCount = row["watch_count"]?.toIntOrNull() ?: 0,
            sourceApp = row["source_app"] ?: "UNKNOWN",
            capturedAt = row["captured_at"]?.toLongOrNull() ?: 0L,
            observationMode = row["observation_mode"] ?: "UNKNOWN",
            sessionId = row["session_id"],
            creatorId = row["creator_id"],
            creatorHandle = row["creator_handle"],
            summary = row["summary"],
            summaryProvenance = row.provenance("summary_prov_"),
            transcript = row["transcript"],
            transcriptProvenance = row.provenance("transcript_prov_"),
            onScreenText = row["on_screen_text"],
            onScreenTextProvenance = row.provenance("on_screen_text_prov_"),
            topic = row["topic"],
            topicProvenance = row.provenance("topic_prov_"),
            extractionKind = row["extraction_kind"] ?: "OTHER",
            sensitivityCategory = row["sensitivity_category"] ?: "NONE",
            mediaBlobId = row["media_blob_id"],
            mediaMime = row["media_mime"],
            mediaSize = row["media_size"]?.toLongOrNull(),
            mediaDurationMs = row["media_duration_ms"]?.toLongOrNull(),
            createdAt = row["created_at"]?.toLongOrNull() ?: 0L,
            updatedAt = row["updated_at"]?.toLongOrNull() ?: 0L,
        )

    private fun Map<String, String?>.provenance(prefix: String) =
        PersistedProvenance(
            modality = this["${prefix}modality"],
            modelId = this["${prefix}model_id"],
            runnerTier = this["${prefix}runner_tier"],
            extractorVersion = this["${prefix}extractor_version"],
            confidence = this["${prefix}confidence"]?.toFloatOrNull(),
            signalState = this["${prefix}signal_state"],
            capturedAt = this["${prefix}captured_at"]?.toLongOrNull(),
        )

    private fun escape(value: String?): String {
        if (value == null) return NULL
        val sb = StringBuilder(value.length)
        for (c in value) {
            when (c) {
                // Backslash FIRST, so a literal "\N" becomes "\\N" and never collides with the null sentinel.
                '\\' -> sb.append("\\\\")
                '\t' -> sb.append("\\t")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun unescape(value: String?): String? {
        if (value == null || value == NULL) return null
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    '\\' -> {
                        sb.append('\\')
                        i += 2
                    }
                    't' -> {
                        sb.append('\t')
                        i += 2
                    }
                    'n' -> {
                        sb.append('\n')
                        i += 2
                    }
                    'r' -> {
                        sb.append('\r')
                        i += 2
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
