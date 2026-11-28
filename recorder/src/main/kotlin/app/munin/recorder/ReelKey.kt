package app.munin.recorder

import java.security.MessageDigest

/**
 * Builds a reel's content fingerprint ([ReelObservation.boundaryKey]) from what identifies it:
 * creator and caption. The same reel watched again gets the same fingerprint, which is what lets a
 * rewatch collapse onto one memory. Null when there is nothing to hash.
 *
 * A fingerprint only describes content. Which reel is on screen right now is decided by
 * [ReelIdentityTracker], which also withholds the fingerprint from a reel known only by its creator.
 */
object ReelKey {
    fun of(
        creator: String?,
        caption: String?,
    ): String? {
        val creatorPart = creator?.trim().orEmpty()
        val captionPart = caption?.trim().orEmpty()
        if (creatorPart.isEmpty() && captionPart.isEmpty()) return null
        // A separator keeps "ab" + "c" apart from "a" + "bc".
        val digest = MessageDigest.getInstance("SHA-1").digest("$creatorPart$SEPARATOR$captionPart".toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * The key form of a caption. A caption's text churns as the player renders it ("… more" expands,
     * a relative time ticks), so the key is built from a normalized core: lower case, with the
     * expander, a trailing relative time and repeated whitespace removed.
     *
     * The whole caption is kept (up to [MAX_KEY_LEN] characters, a bound on hashing, not a lookup
     * length). Cutting it at 60 characters gave every reel in a series with a stock opening the same key.
     */
    fun normalizeCaption(caption: String?): String? = captionCore(caption)?.take(MAX_KEY_LEN)

    /** Convenience: normalize the caption then build the key — the correct default for adapters. */
    fun ofNormalized(
        creator: String?,
        caption: String?,
    ): String? = of(creator, normalizeCaption(caption))

    /**
     * A caption reduced to what stays the same while the player renders it, for comparing two
     * readings of one caption: lower case, with no "… more" expander, no trailing relative time and
     * single spaces. Null when nothing is left.
     */
    fun captionCore(caption: String?): String? {
        caption ?: return null
        var s = caption.lowercase().trim()
        // Strip the expander first, then the ellipsis or punctuation it leaves, then a churning
        // relative-time token, re-trimming after each so their order on screen does not matter.
        s = EXPANDER_END.replace(s, "").trim()
        s = SEE_MORE_END.replace(s, "").trim()
        s = s.trimEnd('…', '.', ' ')
        s = RELATIVE_TIME_END.replace(s, "").trim()
        s = s.trimEnd('…', '.', ' ')
        s = WHITESPACE.replace(s, " ").trim()
        return s.ifBlank { null }
    }

    /**
     * A caption as it should be stored: the text the player showed, without the "… more" expander
     * that follows a cut caption ("… more", "... más", "…और देखें"). Null when nothing is left.
     */
    fun displayCaption(caption: String?): String? {
        caption ?: return null
        return EXPANDER_END.replace(caption.trim(), "").trimEnd().ifBlank { null }
    }

    private const val SEPARATOR = '\u001F'
    private const val MAX_KEY_LEN = 500

    /** An ellipsis that cuts a caption, and up to two short words after it: the expander in any language. */
    private val EXPANDER_END = Regex("""\s*(?:…|\.\.\.)\s*(?:[\p{L}\p{M}]{1,10}(?:\s[\p{L}\p{M}]{1,10})?)?$""")
    private val SEE_MORE_END = Regex("""(?<![\p{L}\p{M}\p{N}])(?:see )?more$""")
    private val RELATIVE_TIME_END = Regex("""\s+\p{N}+\s?[smhdw]$|(?<![\p{L}\p{M}\p{N}])now$""")
    private val WHITESPACE = Regex("""\s+""")
}
