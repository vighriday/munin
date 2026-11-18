package app.munin.vault.internal

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Lossless little-endian float32 ⇄ blob codec for persisted embeddings (matches the entity contract). */
internal object VectorCodec {
    fun encode(vector: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(vector.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        vector.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    fun decode(bytes: ByteArray): FloatArray {
        // A float32 blob must be a whole number of 4-byte floats. A non-multiple length means a
        // truncated/corrupt row — flooring it would silently yield a wrong-dimension vector (which
        // then scores as similarity 0 forever). Fail fast on the corruption instead.
        require(bytes.size % Float.SIZE_BYTES == 0) {
            "embedding blob length ${bytes.size} is not a multiple of ${Float.SIZE_BYTES}"
        }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(bytes.size / Float.SIZE_BYTES)
        for (i in out.indices) out[i] = buffer.float
        return out
    }
}
