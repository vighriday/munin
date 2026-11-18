package app.munin.vault

import java.io.InputStream
import java.io.OutputStream

/** What a completed export wrote. */
data class BackupResult(val memoryCount: Int)

/** What a completed restore merged in. */
data class RestoreResult(val restored: Int, val skipped: Int)

/** Why a backup or restore could not complete. Carries a message fit to show the user directly. */
class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Export and restore the memory corpus as a passphrase-encrypted archive. Without this,
 * device loss, a factory reset, a reinstall, or a biometric re-enrol (which invalidates the Keystore
 * key) destroys every memory permanently.
 *
 * **Scope, stated honestly.** The archive carries Memory Objects with their full per-field provenance.
 * It deliberately does NOT carry: media blobs (large, and re-derivable only from the source app),
 * embeddings (recomputed on demand from the restored text), the audit trail, or settings. A restore
 * therefore rebuilds the searchable corpus, not the byte-for-byte database.
 *
 * The passphrase is the user's alone — there is no escrow and no recovery. That is what makes the file
 * safe to keep in ordinary cloud storage, and it means a forgotten passphrase is unrecoverable.
 */
interface BackupService {
    /** How many memories an export would write right now. */
    suspend fun memoryCount(): Int

    /**
     * Write every memory to [destination] as an encrypted archive. The stream is closed by the caller.
     * Throws [BackupException] on any failure; a partial file is the caller's to discard.
     */
    suspend fun export(
        destination: OutputStream,
        passphrase: CharArray,
    ): BackupResult

    /**
     * Merge an archive read from [source] into the vault. **Merge, not replace**: existing memories are
     * left untouched and only ids not already present are inserted, so restoring onto a device that has
     * been capturing since the backup was taken never destroys the newer memories. Throws
     * [BackupException] on a wrong passphrase, a tampered file, or an unreadable format.
     */
    suspend fun restore(
        source: InputStream,
        passphrase: CharArray,
    ): RestoreResult
}
