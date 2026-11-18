package app.munin.recorder

import java.security.MessageDigest

/**
 * Builds the stable per-reel [ReelObservation.boundaryKey] from the fields that identify a reel
 * (creator + caption). A hash keeps it compact and comparable; identical reel → identical key,
 * new reel → new key, which is exactly what the Segmenter uses to detect a boundary. Blank when
 * there is nothing identifying to hash (caller then treats it as no-boundary).
 */
object ReelKey {
    fun of(
        creator: String?,
        caption: String?,
    ): String? {
        val basis = listOfNotNull(creator?.trim(), caption?.trim()).filter { it.isNotEmpty() }
        if (basis.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-1").digest(basis.joinToString("").toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * The boundary key must be built from a NORMALIZED caption, not the raw content-description
     * A reel's caption text mutates as the player renders — "…more" expands to the full
     * text, relative-time / hashtag chrome churns — so hashing the raw string mints a NEW key on every
     * metadata tick, splitting one reel into several WatchSpans (phantom reels, inflated watch counts).
     * Normalizing to a stable core before hashing collapses those ticks to one key.
     *
     * This is the single source of truth for both adapters (IG had its own private copy; YouTube had
     * none and was therefore phantom-splitting every Short). Callers should pass captions through here
     * before [of].
     */
    fun normalizeCaption(caption: String?): String? {
        caption ?: return null
        var s = caption.lowercase().trim()
        // Strip the volatile "…more"/"more" expander first, THEN the trailing ellipsis/punctuation it
        // leaves behind, THEN a churning relative-time token — each followed by a re-trim so ordering
        // of these fragments (…more vs more… vs " …") doesn't change the stable core.
        s = SEE_MORE_END.replace(s, "").trim()
        s = s.trimEnd('…', '.', ' ')
        s = RELATIVE_TIME_END.replace(s, "").trim()
        s = s.trimEnd('…', '.', ' ')
        s = WHITESPACE.replace(s, " ").trim()
        return s.take(MAX_KEY_LEN).ifBlank { null }
    }

    /** Convenience: normalize the caption then build the key — the correct default for adapters. */
    fun ofNormalized(
        creator: String?,
        caption: String?,
    ): String? = of(creator, normalizeCaption(caption))

    private const val MAX_KEY_LEN = 60
    private val SEE_MORE_END = Regex("""\b(see )?more$""")
    private val RELATIVE_TIME_END = Regex("""\s+\d+\s?[smhdw]$|\bnow$""")
    private val WHITESPACE = Regex("""\s+""")
}
