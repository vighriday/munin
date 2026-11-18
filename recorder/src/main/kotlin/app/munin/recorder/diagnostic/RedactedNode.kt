package app.munin.recorder.diagnostic

import java.security.MessageDigest

/**
 * A single node's STRUCTURE, with all human-readable text redacted (diagnostic capture mode).
 * Carries the view-id / class / position we want to
 * prove the surface gate against — and, for any text or content-description, only its LENGTH and a
 * short hash. The raw string is never stored, so a private message body physically cannot enter a
 * diagnostic dump.
 */
data class RedactedNode(
    val viewId: String?,
    val className: String?,
    val depth: Int,
    val childIndex: Int,
    val textLen: Int,
    val textHash: String?,
    val descLen: Int,
    val descHash: String?,
    /** Whether the framework reports this node as actually visible to the user. Instagram mounts every
     *  bottom-nav tab in one window, so this is what separates the on-screen reel from the offscreen
     *  DM/feed tabs — the signal the visibility-scoped harvest relies on. */
    val visibleToUser: Boolean = false,
)

/** Builds [RedactedNode]s. Pure + deterministic — text goes in, only length+hash comes out. */
object Redaction {
    fun node(
        viewId: String?,
        className: String?,
        depth: Int,
        childIndex: Int,
        text: String?,
        desc: String?,
        visibleToUser: Boolean = false,
    ): RedactedNode =
        RedactedNode(
            viewId = viewId,
            className = className,
            depth = depth,
            childIndex = childIndex,
            textLen = text?.length ?: 0,
            textHash = hash(text),
            descLen = desc?.length ?: 0,
            descHash = hash(desc),
            visibleToUser = visibleToUser,
        )

    /** 8-hex-char SHA-256 prefix of [value], or null if blank. Enough to tell nodes apart; far too
     *  short and one-way to reconstruct any text from.
     *
     *  Internal rather than private so the action-inventory probe fingerprints over-long control
     *  labels the same way, instead of growing a second, subtly different redaction. */
    internal fun hash(value: String?): String? {
        val v = value?.takeIf { it.isNotEmpty() } ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(v.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(HASH_LEN)
    }

    private const val HASH_LEN = 8
}
