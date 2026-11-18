package app.munin.core.ml.provision

import java.io.File
import java.security.MessageDigest

/**
 * Streaming SHA-256 of a file, as lowercase hex. Chunked (64 KiB) so a hundreds-of-MB `.task` is never
 * loaded wholly into memory — hashing a large model on a low-RAM device must not itself OOM. Mirrors the
 * hex-digest idiom already used for reel keys ([app.munin.recorder.ReelKey]).
 */
object Sha256 {
    private const val BUFFER_BYTES = 1 shl 16 // 64 KiB

    fun of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
