package app.munin.vault.internal

import android.content.Context
import app.munin.core.crypto.Encryptor
import app.munin.core.crypto.KeyVault
import app.munin.core.model.Uuid
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stores raw captured media as **encrypted** blobs on internal storage. Raw bytes
 * never leave the device — this is the hard invariant (0 bytes raw-media egress).
 * Each blob is sealed with a Keystore-backed AES-GCM key.
 */
@Singleton
internal class MediaBlobStore
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val keyVault: KeyVault,
        private val encryptor: Encryptor,
    ) {
        private val dir: File by lazy { File(context.filesDir, "media").apply { mkdirs() } }
        private val key by lazy { keyVault.getOrCreateKey(MEDIA_KEY_ALIAS) }

        /** Encrypts [bytes] to a new blob and returns its id. Atomic: writes to a temp file and
         *  renames, so a crash mid-write never leaves a truncated/corrupt blob at the final path. */
        fun store(bytes: ByteArray): String {
            val blobId = Uuid.v7()
            val target = File(dir, blobId)
            val tmp = File(dir, "$blobId.tmp")
            tmp.writeBytes(encryptor.encrypt(key, bytes))
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            return blobId
        }

        /**
         * Decrypts and returns the blob for [blobId], or `null` if it is missing **or unreadable**.
         * A corrupt/truncated blob, or one sealed under a since-invalidated Keystore key, decrypts
         * to an AEADBadTagException/GeneralSecurityException — treat that as a miss, never a crash
         * (callers contract on a nullable result).
         */
        fun read(blobId: String): ByteArray? {
            val file = File(dir, blobId)
            if (!file.exists()) return null
            return runCatching { encryptor.decrypt(key, file.readBytes()) }.getOrNull()
        }

        fun delete(blobId: String): Boolean = File(dir, blobId).delete()

        /**
         * Delete every stored blob. Returns how many files were removed.
         *
         * Part of the erase-everything path: wiping the database while leaving the
         * encrypted media files on disk would tell the user their memories are gone while the
         * heaviest artefacts of them are still sitting in app storage.
         */
        fun deleteAll(): Int {
            val files = dir.listFiles() ?: return 0
            return files.count { it.isFile && it.delete() }
        }

        private companion object {
            const val MEDIA_KEY_ALIAS = "munin_media_key"
        }
    }
