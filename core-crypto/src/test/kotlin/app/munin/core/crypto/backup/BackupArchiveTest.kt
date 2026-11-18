package app.munin.core.crypto.backup

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Proves the backup container's guarantees. A low iteration count is used throughout so
 * the suite stays fast — the parameter is persisted per-archive, which is exactly what makes that
 * possible, and the downgrade test proves the count can't be tampered with.
 */
class BackupArchiveTest {
    private val iterations = 1_000
    private val passphrase = "correct horse battery staple".toCharArray()
    private val payload = """{"memories":[{"id":"m1","summary":"toss pasta off the heat"}]}""".toByteArray()

    private fun seal(
        data: ByteArray = payload,
        pass: CharArray = passphrase,
    ) = BackupArchive.seal(data, pass, iterations = iterations)

    @Test
    fun `round-trips the payload`() {
        val opened = BackupArchive.open(seal(), passphrase)
        assertThat(opened).isEqualTo(payload)
    }

    @Test
    fun `the archive does not contain the plaintext`() {
        val archive = seal()
        // The whole point: a backup sitting in cloud storage must not leak its contents.
        assertThat(String(archive, Charsets.ISO_8859_1)).doesNotContain("toss pasta off the heat")
    }

    @Test
    fun `a wrong passphrase is refused`() {
        val archive = seal()
        val e =
            assertThrows(BackupArchiveException::class.java) {
                BackupArchive.open(archive, "wrong passphrase".toCharArray())
            }
        // Deliberately does not distinguish wrong-passphrase from tampering.
        assertThat(e).hasMessageThat().contains("wrong passphrase, or this backup has been altered")
    }

    @Test
    fun `tampered ciphertext is refused`() {
        val archive = seal()
        archive[archive.size - 1] = (archive[archive.size - 1] + 1).toByte()

        assertThrows(BackupArchiveException::class.java) { BackupArchive.open(archive, passphrase) }
    }

    @Test
    fun `a downgraded iteration count is refused — the header is authenticated`() {
        val archive = seal()
        // The header must be cleartext (the reader needs the KDF params), so an attacker can edit it.
        // Binding it as GCM AAD is what makes that edit fail instead of silently weakening the KDF.
        // Iterations live at offset 9 (8 magic + 1 version), big-endian.
        archive[9] = 0
        archive[10] = 0
        archive[11] = 0
        archive[12] = 1 // iterations := 1

        assertThrows(BackupArchiveException::class.java) { BackupArchive.open(archive, passphrase) }
    }

    @Test
    fun `a tampered salt is refused`() {
        val archive = seal()
        archive[13] = (archive[13] + 1).toByte() // first salt byte

        assertThrows(BackupArchiveException::class.java) { BackupArchive.open(archive, passphrase) }
    }

    @Test
    fun `a foreign file is rejected as not a Munin backup`() {
        val notOurs = ByteArray(128) { it.toByte() }
        val e = assertThrows(BackupArchiveException::class.java) { BackupArchive.open(notOurs, passphrase) }
        assertThat(e).hasMessageThat().contains("not a Munin backup")
    }

    @Test
    fun `a truncated archive fails cleanly rather than crashing`() {
        val e =
            assertThrows(BackupArchiveException::class.java) {
                BackupArchive.open(seal().copyOfRange(0, 20), passphrase)
            }
        assertThat(e).hasMessageThat().contains("too short")
    }

    @Test
    fun `sealing twice yields different bytes — salt and IV are random`() {
        // Identical plaintext under an identical passphrase must not produce an identical file, or
        // an observer could tell that two backups have the same contents.
        assertThat(seal()).isNotEqualTo(seal())
    }

    @Test
    fun `an empty passphrase is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupArchive.seal(payload, CharArray(0), iterations = iterations)
        }
    }

    @Test
    fun `an empty payload round-trips`() {
        assertThat(BackupArchive.open(seal(data = ByteArray(0)), passphrase)).isEmpty()
    }

    @Test
    fun `a large payload round-trips intact`() {
        val large = ByteArray(1 shl 20) { (it % 251).toByte() } // 1 MiB
        assertThat(BackupArchive.open(seal(data = large), passphrase)).isEqualTo(large)
    }
}
