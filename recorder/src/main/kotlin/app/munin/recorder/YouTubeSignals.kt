package app.munin.recorder

/**
 * Locale-independent recognition of the YouTube Shorts player.
 *
 * YouTube exposes almost no view-ids, so meaning lives in content-description text — which is
 * **localized**. The previous gate required the literal English `"Go to channel "`, which made it a
 * hard language lock: on a Spanish, Hindi, Arabic, or Portuguese phone the Shorts player was never
 * recognized and Munin captured **nothing, ever**, with no error shown.
 *
 * The fix is to stop treating one English string as the proof. A channel reference is recognized by:
 *  1. an `@handle`, which YouTube renders identically in every language, or
 *  2. a known localized lead-in ([CHANNEL_PREFIXES]), or
 *  3. the English phrase (now just one entry in that table).
 *
 * Signal (1) is what makes this genuinely global rather than "global for the fifteen languages we
 * happened to list" — the table is a best-effort accelerator, not the guarantee.
 *
 * Shared by [SurfaceClassifier] and the YouTube adapter so the surface gate and the extractor can
 * never disagree about what counts as the player.
 */
object YouTubeSignals {
    /**
     * Localized "go to channel" lead-ins. Best-effort and deliberately incomplete — a language missing
     * here still captures via the `@handle` signal, which is why absence from this list degrades
     * quality rather than breaking capture.
     */
    val CHANNEL_PREFIXES =
        listOf(
            // en
            "Go to channel",
            // es
            "Ir al canal",
            // pt
            "Ir para o canal",
            // fr
            "Accéder à la chaîne",
            // de
            "Zum Kanal",
            // it
            "Vai al canale",
            // id
            "Buka channel",
            // hi
            "चैनल पर जाएं",
            // bn
            "চ্যানেলে যান",
            // ar
            "الانتقال إلى القناة",
            // ru
            "Перейти на канал",
            // ja
            "チャンネルに移動",
            // ko
            "채널로 이동",
            // zh-Hans
            "转到频道",
            // zh-Hant
            "前往頻道",
            // tr
            "Kanala git",
            // vi
            "Chuyển đến kênh",
            // th
            "ไปที่ช่อง",
            // pl
            "Przejdź do kanału",
            // nl
            "Ga naar kanaal",
        )

    /**
     * A YouTube channel handle. Handles render the same in every locale, so this is the one channel
     * signal that does not depend on UI language. Handles may use any script, so letters are Unicode.
     */
    private const val HANDLE_CHARS = """[\p{L}\p{M}\p{N}._-]"""
    private val HANDLE = Regex("""@$HANDLE_CHARS{2,}""")

    /** A node that is a handle and nothing else ("@chefdaily"). */
    private val HANDLE_ONLY = Regex("""@$HANDLE_CHARS{2,}[.!,:;]*""")

    /** A short label of up to five words that ends in a handle ("Subscribe to @chef.", "Gå til kanalen @chef"). */
    private val LABEL_ENDING_IN_HANDLE = Regex("""(?:[^@\s]+\s+){1,5}@$HANDLE_CHARS{2,}[.!,:;]*""")

    /**
     * True when [value] refers to a channel — in ANY language: a known lead-in, a bare handle, or a
     * short label that ends in a handle. A caption that merely mentions someone ("Try this pasta with
     * @friend tonight") is not a channel reference, so it stays a caption and never becomes the creator.
     */
    fun isChannelReference(value: String?): Boolean {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) return false
        if (hasChannelLeadIn(v)) return true
        return HANDLE_ONLY.matches(v) || LABEL_ENDING_IN_HANDLE.matches(v)
    }

    /**
     * The value that names the Short's channel, picked by how certain it is: a known lead-in first,
     * then a bare handle, then a short label ending in a handle. Tree order alone let an @mention drawn
     * above the channel button become the creator.
     */
    fun channelReferenceIn(values: List<String>): String? {
        val trimmed = values.map { it.trim() }
        return trimmed.firstOrNull(::hasChannelLeadIn)
            ?: trimmed.firstOrNull { HANDLE_ONLY.matches(it) }
            ?: trimmed.firstOrNull { LABEL_ENDING_IN_HANDLE.matches(it) }
    }

    /**
     * The creator from a channel-reference description, or null when none can be read honestly.
     *
     * Prefers the `@handle` (exact, locale-independent), without trailing punctuation. Falls back to
     * stripping a known localized lead-in. Returns null rather than guessing — storing the raw chrome
     * string as a creator handle is the bug this replaces.
     */
    fun creatorFrom(value: String?): String? {
        val v = value?.trim().orEmpty()
        if (!isChannelReference(v)) return null
        HANDLE.find(v)?.let { return it.value.trimEnd('.') }
        val prefix = CHANNEL_PREFIXES.firstOrNull { v.startsWith(it, ignoreCase = true) } ?: return null
        return v.substring(prefix.length).trim().trimStart(':', '-', '–').trim().trimEnd('.').ifBlank { null }
    }

    private fun hasChannelLeadIn(value: String): Boolean =
        CHANNEL_PREFIXES.any { value.startsWith(it, ignoreCase = true) }

    /**
     * A text-input node is present — i.e. a compose box is on screen (comment sheet, search, DM).
     *
     * This is the **locale-independent** half of the comments-sheet deny. The existing English hint
     * list ("Add a comment", "Reply to", …) silently fails open in every other language, and that only
     * became reachable once the allow-gate above stopped being English-locked: before, non-English
     * captured nothing at all, so nothing could leak. A class name is the same in every locale, so this
     * denies a comment sheet on a Hindi phone exactly as it does on an English one.
     */
    fun hasTextInput(fields: List<NodeField>): Boolean =
        fields.any { f ->
            f.visibleToUser && f.className?.contains("EditText", ignoreCase = true) == true
        }
}
