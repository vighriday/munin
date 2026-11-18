package app.munin.vault.internal.backup

import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.PersistedProvenance
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class MemoryBackupCodecTest {
    private fun prov(tag: String) =
        PersistedProvenance(
            modality = "FUSED",
            modelId = "gemma-e4b@litert-lm",
            runnerTier = "ON_DEVICE_HIGH",
            extractorVersion = "extractor@$tag",
            confidence = 0.75f,
            signalState = "OK",
            capturedAt = 1_723_600_000_000L,
        )

    private fun memory(
        id: String = "018f-aaaa",
        summary: String? = "toss pasta off the heat",
    ) = MemoryObjectEntity(
        id = id,
        contentFingerprint = "fp-$id",
        watchCount = 3,
        sourceApp = "INSTAGRAM_REELS",
        capturedAt = 1_723_600_000_000L,
        observationMode = "PASSIVE",
        sessionId = "sess-1",
        creatorId = "creator-1",
        creatorHandle = "@chef",
        summary = summary,
        summaryProvenance = prov("s"),
        transcript = "first add the garlic",
        transcriptProvenance = prov("t"),
        onScreenText = null,
        onScreenTextProvenance = PersistedProvenance.ABSENT,
        topic = "cooking",
        topicProvenance = prov("k"),
        extractionKind = "RECIPE",
        sensitivityCategory = "NONE",
        mediaBlobId = "blob-1",
        mediaMime = "video/mp4",
        mediaSize = 4096L,
        mediaDurationMs = 15_000L,
        createdAt = 1_723_600_000_001L,
        updatedAt = 1_723_600_000_002L,
    )

    @Test
    fun `round-trips a memory with full fidelity`() {
        val original = memory()
        val restored = MemoryBackupCodec.decode(MemoryBackupCodec.encode(listOf(original))).single()
        // Full equality — provenance included. A restored memory must not lie about its origin.
        assertThat(restored).isEqualTo(original)
    }

    @Test
    fun `round-trips many memories in order`() {
        val all = (1..25).map { memory(id = "id-$it", summary = "summary $it") }
        assertThat(MemoryBackupCodec.decode(MemoryBackupCodec.encode(all))).isEqualTo(all)
    }

    @Test
    fun `an empty vault round-trips to an empty list`() {
        assertThat(MemoryBackupCodec.decode(MemoryBackupCodec.encode(emptyList()))).isEmpty()
    }

    @Test
    fun `nulls survive as nulls, not empty strings`() {
        val sparse = memory(summary = null).copy(contentFingerprint = null, sessionId = null, mediaSize = null)
        val restored = MemoryBackupCodec.decode(MemoryBackupCodec.encode(listOf(sparse))).single()

        assertThat(restored.summary).isNull()
        assertThat(restored.contentFingerprint).isNull()
        assertThat(restored.sessionId).isNull()
        assertThat(restored.mediaSize).isNull()
        assertThat(restored).isEqualTo(sparse)
    }

    @Test
    fun `tabs and newlines inside a caption cannot break the record structure`() {
        // A real caption contains newlines; unescaped it would split one memory into several records.
        val nasty = memory(summary = "line one\nline two\tcolumn\r\nend")
        val restored = MemoryBackupCodec.decode(MemoryBackupCodec.encode(listOf(nasty))).single()

        assertThat(restored.summary).isEqualTo("line one\nline two\tcolumn\r\nend")
        assertThat(restored).isEqualTo(nasty)
    }

    @Test
    fun `a literal null sentinel in the text is not mistaken for null`() {
        // The value "\N" is the null marker; escaping backslash first keeps them distinct.
        val tricky = memory(summary = "\\N")
        val restored = MemoryBackupCodec.decode(MemoryBackupCodec.encode(listOf(tricky))).single()

        assertThat(restored.summary).isEqualTo("\\N")
    }

    @Test
    fun `a trailing backslash round-trips`() {
        val tricky = memory(summary = "ends with a backslash \\")
        assertThat(MemoryBackupCodec.decode(MemoryBackupCodec.encode(listOf(tricky))).single().summary)
            .isEqualTo("ends with a backslash \\")
    }

    @Test
    fun `unknown columns from a newer build are ignored`() {
        val encoded = MemoryBackupCodec.encode(listOf(memory()))
        val lines = encoded.split('\n').toMutableList()
        lines[1] = lines[1] + "\tfuture_column" // header gains a column
        lines[2] = lines[2] + "\tfuture value" // record gains its value

        val restored = MemoryBackupCodec.decode(lines.joinToString("\n")).single()
        assertThat(restored).isEqualTo(memory())
    }

    @Test
    fun `records are addressed by column name, not position`() {
        // Reversing the column order must not shift a single field.
        val encoded = MemoryBackupCodec.encode(listOf(memory())).split('\n').filter { it.isNotEmpty() }
        val header = encoded[1].split('\t')
        val values = encoded[2].split('\t')
        val reordered =
            listOf(
                encoded[0],
                header.reversed().joinToString("\t"),
                values.reversed().joinToString("\t"),
            ).joinToString("\n")

        assertThat(MemoryBackupCodec.decode(reordered).single()).isEqualTo(memory())
    }

    @Test
    fun `a missing column decodes as absent rather than corrupting the record`() {
        val lines = MemoryBackupCodec.encode(listOf(memory())).split('\n').filter { it.isNotEmpty() }
        val header = lines[1].split('\t')
        val values = lines[2].split('\t')
        val dropAt = header.indexOf("topic")
        val trimmed =
            listOf(
                lines[0],
                header.filterIndexed { i, _ -> i != dropAt }.joinToString("\t"),
                values.filterIndexed { i, _ -> i != dropAt }.joinToString("\t"),
            ).joinToString("\n")

        val restored = MemoryBackupCodec.decode(trimmed).single()
        assertThat(restored.topic).isNull()
        assertThat(restored.summary).isEqualTo("toss pasta off the heat") // everything else intact
    }

    @Test
    fun `a foreign body is rejected`() {
        assertThrows(BackupFormatException::class.java) {
            MemoryBackupCodec.decode("some other file\ncolumns\nrows")
        }
    }

    @Test
    fun `a newer format version is refused rather than silently misread`() {
        val encoded =
            MemoryBackupCodec.encode(listOf(memory()))
                .replaceFirst("MUNIN-MEMORY-BACKUP\t1", "MUNIN-MEMORY-BACKUP\t99")

        val e = assertThrows(BackupFormatException::class.java) { MemoryBackupCodec.decode(encoded) }
        assertThat(e).hasMessageThat().contains("newer version")
    }

    @Test
    fun `a truncated body is rejected`() {
        assertThrows(BackupFormatException::class.java) { MemoryBackupCodec.decode("") }
    }
}
