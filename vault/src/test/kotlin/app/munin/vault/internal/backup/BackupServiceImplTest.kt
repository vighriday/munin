package app.munin.vault.internal.backup

import app.munin.core.common.MuninLogger
import app.munin.core.database.entity.MemoryObjectEntity
import app.munin.core.database.entity.PersistedProvenance
import app.munin.vault.BackupException
import app.munin.vault.FakeMemoryDao
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * End-to-end proof of the backup path: memories out of the database, through the codec
 * and the encrypted archive, and back into a *different* database — which is the situation a backup
 * actually exists for.
 */
class BackupServiceImplTest {
    private val noopLogger =
        object : MuninLogger {
            override fun d(
                tag: String,
                message: String,
            ) = Unit

            override fun i(
                tag: String,
                message: String,
            ) = Unit

            override fun w(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit

            override fun e(
                tag: String,
                message: String,
                throwable: Throwable?,
            ) = Unit
        }

    private val passphrase = "a strong backup passphrase".toCharArray()

    private fun memory(id: String) =
        MemoryObjectEntity(
            id = id,
            contentFingerprint = "fp-$id",
            watchCount = 1,
            sourceApp = "INSTAGRAM_REELS",
            capturedAt = 1_723_600_000_000L,
            observationMode = "PASSIVE",
            sessionId = "sess",
            creatorId = null,
            creatorHandle = "@chef",
            summary = "summary for $id",
            summaryProvenance =
                PersistedProvenance(
                    modality = "FUSED",
                    modelId = "deterministic-extractive@1",
                    runnerTier = "ON_DEVICE_LOW",
                    extractorVersion = "v1",
                    confidence = 0.5f,
                    signalState = "OK",
                    capturedAt = 1_723_600_000_000L,
                ),
            transcript = null,
            transcriptProvenance = PersistedProvenance.ABSENT,
            onScreenText = null,
            onScreenTextProvenance = PersistedProvenance.ABSENT,
            topic = "cooking",
            topicProvenance = PersistedProvenance.ABSENT,
            extractionKind = "RECIPE",
            sensitivityCategory = "NONE",
            mediaBlobId = null,
            mediaMime = null,
            mediaSize = null,
            mediaDurationMs = null,
            createdAt = 1L,
            updatedAt = 2L,
        )

    private fun service(dao: FakeMemoryDao) = BackupServiceImpl(dao, noopLogger)

    private suspend fun exportFrom(dao: FakeMemoryDao): ByteArray {
        val out = ByteArrayOutputStream()
        service(dao).export(out, passphrase)
        return out.toByteArray()
    }

    @Test
    fun `memories survive export and restore into a different vault`() =
        runTest {
            val source = FakeMemoryDao().apply { seed(memory("a"), memory("b"), memory("c")) }
            val archive = exportFrom(source)

            val target = FakeMemoryDao()
            val result = service(target).restore(ByteArrayInputStream(archive), passphrase)

            assertThat(result.restored).isEqualTo(3)
            assertThat(result.skipped).isEqualTo(0)
            // Full fidelity, provenance included.
            assertThat(target.getById("a")).isEqualTo(memory("a"))
            assertThat(target.getById("c")).isEqualTo(memory("c"))
        }

    @Test
    fun `restore merges — memories captured since the backup are not destroyed`() =
        runTest {
            val source = FakeMemoryDao().apply { seed(memory("a"), memory("b")) }
            val archive = exportFrom(source)

            // The target already holds "a" plus a memory captured AFTER the backup was taken.
            val newer = memory("z").copy(summary = "captured after the backup")
            val target = FakeMemoryDao().apply { seed(memory("a"), newer) }
            val result = service(target).restore(ByteArrayInputStream(archive), passphrase)

            assertThat(result.restored).isEqualTo(1) // only "b" was new
            assertThat(result.skipped).isEqualTo(1) // "a" was already present
            assertThat(target.getById("z")).isEqualTo(newer) // the newer memory is untouched
            assertThat(target.countAll()).isEqualTo(3)
        }

    @Test
    fun `restoring the same archive twice changes nothing the second time`() =
        runTest {
            val archive = exportFrom(FakeMemoryDao().apply { seed(memory("a"), memory("b")) })
            val target = FakeMemoryDao()

            service(target).restore(ByteArrayInputStream(archive), passphrase)
            val second = service(target).restore(ByteArrayInputStream(archive), passphrase)

            assertThat(second.restored).isEqualTo(0)
            assertThat(second.skipped).isEqualTo(2)
            assertThat(target.countAll()).isEqualTo(2)
        }

    @Test
    fun `a wrong passphrase fails with a message fit to show the user`() =
        runTest {
            val archive = exportFrom(FakeMemoryDao().apply { seed(memory("a")) })
            val target = FakeMemoryDao()

            val e =
                assertThrows(BackupException::class.java) {
                    kotlinx.coroutines.runBlocking {
                        service(target).restore(ByteArrayInputStream(archive), "wrong".toCharArray())
                    }
                }
            assertThat(e).hasMessageThat().contains("wrong passphrase")
            assertThat(target.countAll()).isEqualTo(0) // nothing partially written
        }

    @Test
    fun `a tampered archive is refused and imports nothing`() =
        runTest {
            val archive = exportFrom(FakeMemoryDao().apply { seed(memory("a"), memory("b")) })
            archive[archive.size / 2] = (archive[archive.size / 2] + 1).toByte()
            val target = FakeMemoryDao()

            assertThrows(BackupException::class.java) {
                kotlinx.coroutines.runBlocking {
                    service(target).restore(ByteArrayInputStream(archive), passphrase)
                }
            }
            assertThat(target.countAll()).isEqualTo(0)
        }

    @Test
    fun `an empty vault exports and restores cleanly`() =
        runTest {
            val archive = exportFrom(FakeMemoryDao())
            val target = FakeMemoryDao()

            assertThat(service(target).restore(ByteArrayInputStream(archive), passphrase).restored).isEqualTo(0)
        }

    @Test
    fun `a corpus larger than one page is fully exported`() =
        runTest {
            // Guards the paging loop: an off-by-one there silently truncates the backup, which is the
            // worst possible failure for a feature whose whole job is not losing data.
            val many = (1..1_203).map { memory("id-%05d".format(it)) }
            val source = FakeMemoryDao().apply { seed(*many.toTypedArray()) }
            val archive = exportFrom(source)

            val target = FakeMemoryDao()
            val result = service(target).restore(ByteArrayInputStream(archive), passphrase)

            assertThat(result.restored).isEqualTo(1_203)
            assertThat(target.countAll()).isEqualTo(1_203)
        }

    @Test
    fun `the archive does not contain memory text in the clear`() =
        runTest {
            val archive = exportFrom(FakeMemoryDao().apply { seed(memory("a")) })
            assertThat(String(archive, Charsets.ISO_8859_1)).doesNotContain("summary for a")
        }
}
