package app.munin.core.model

import java.security.SecureRandom

/**
 * UUIDv7 generation. Every identifier in Munin is a String UUIDv7 (cross-document
 * reconciliation: IDs are String, not Long). v7 embeds a 48-bit Unix-millis prefix,
 * so IDs are **time-sortable** — useful for chronological scans and stable ordering
 * without a separate timestamp column.
 *
 * Layout (RFC 9562):
 * ```
 * 0                   1                   2                   3
 * 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
 * |                          unix_ts_ms (48)                      |ver|   rand_a  |
 * |var|                        rand_b (62)                                        |
 * ```
 */
object Uuid {
    private val secureRandom = SecureRandom()

    /**
     * Builds a UUIDv7 string. [unixMillis] and [random] are injectable so the
     * generator is deterministic in tests.
     */
    fun v7(
        unixMillis: Long = System.currentTimeMillis(),
        random: SecureRandom = secureRandom,
    ): String {
        val bytes = ByteArray(UUID_BYTES)
        random.nextBytes(bytes)

        // 48-bit big-endian timestamp into bytes[0..5].
        bytes[0] = (unixMillis ushr 40).toByte()
        bytes[1] = (unixMillis ushr 32).toByte()
        bytes[2] = (unixMillis ushr 24).toByte()
        bytes[3] = (unixMillis ushr 16).toByte()
        bytes[4] = (unixMillis ushr 8).toByte()
        bytes[5] = unixMillis.toByte()

        // Version 7 in the high nibble of byte 6.
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x70).toByte()
        // RFC 4122 variant (10xx) in the high bits of byte 8.
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()

        return format(bytes)
    }

    private fun format(b: ByteArray): String {
        val sb = StringBuilder(UUID_STRING_LENGTH)
        for (i in 0 until UUID_BYTES) {
            sb.append(HEX[(b[i].toInt() ushr 4) and 0x0F])
            sb.append(HEX[b[i].toInt() and 0x0F])
            if (i in DASH_POSITIONS) sb.append('-')
        }
        return sb.toString()
    }

    private const val UUID_BYTES = 16
    private const val UUID_STRING_LENGTH = 36
    private val HEX = "0123456789abcdef".toCharArray()

    // Byte indices after which a UUID hyphen is inserted.
    private val DASH_POSITIONS = intArrayOf(3, 5, 7, 9)
}

/** Marker for the identifier value classes so they share one contract. */
sealed interface MuninId {
    val value: String
}

private fun requireId(value: String) = require(value.isNotBlank()) { "id must not be blank" }

@JvmInline
value class MemoryId(override val value: String) : MuninId {
    init {
        requireId(value)
    }

    override fun toString(): String = value

    companion object {
        fun new(): MemoryId = MemoryId(Uuid.v7())
    }
}

@JvmInline
value class CaptureEventId(override val value: String) : MuninId {
    init {
        requireId(value)
    }

    override fun toString(): String = value

    companion object {
        fun new(): CaptureEventId = CaptureEventId(Uuid.v7())
    }
}

@JvmInline
value class SessionId(override val value: String) : MuninId {
    init {
        requireId(value)
    }

    override fun toString(): String = value

    companion object {
        fun new(): SessionId = SessionId(Uuid.v7())
    }
}

@JvmInline
value class WatchSpanId(override val value: String) : MuninId {
    init {
        requireId(value)
    }

    override fun toString(): String = value

    companion object {
        fun new(): WatchSpanId = WatchSpanId(Uuid.v7())
    }
}

@JvmInline
value class EntityId(override val value: String) : MuninId {
    init {
        requireId(value)
    }

    override fun toString(): String = value

    companion object {
        fun new(): EntityId = EntityId(Uuid.v7())
    }
}

@JvmInline
value class TopicId(override val value: String) : MuninId {
    init {
        requireId(value)
    }

    override fun toString(): String = value

    companion object {
        fun new(): TopicId = TopicId(Uuid.v7())
    }
}

@JvmInline
value class CreatorId(override val value: String) : MuninId {
    init {
        requireId(value)
    }

    override fun toString(): String = value

    companion object {
        fun new(): CreatorId = CreatorId(Uuid.v7())
    }
}

@JvmInline
value class EdgeId(override val value: String) : MuninId {
    init {
        requireId(value)
    }

    override fun toString(): String = value

    companion object {
        fun new(): EdgeId = EdgeId(Uuid.v7())
    }
}
