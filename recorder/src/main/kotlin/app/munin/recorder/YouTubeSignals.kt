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
     * A YouTube channel handle. Handles are ASCII-ish and rendered the same in every locale, so this
     * is the one channel signal that does not depend on UI language at all.
     */
    private val HANDLE = Regex("@[A-Za-z0-9._-]{2,}")

    /** True when [value] refers to a channel — in ANY language. */
    fun isChannelReference(value: String?): Boolean {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) return false
        return HANDLE.containsMatchIn(v) || CHANNEL_PREFIXES.any { v.startsWith(it, ignoreCase = true) }
    }

    /**
     * The creator from a channel-reference description, or null when none can be read honestly.
     *
     * Prefers the `@handle` (exact, locale-independent). Falls back to stripping a known localized
     * lead-in. Returns null rather than guessing — storing the raw chrome string as a creator handle
     * is the bug this replaces (a casing/locale mismatch used to persist "Go to channel @user" whole).
     */
    fun creatorFrom(value: String?): String? {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) return null
        HANDLE.find(v)?.let { return it.value }
        val prefix = CHANNEL_PREFIXES.firstOrNull { v.startsWith(it, ignoreCase = true) } ?: return null
        return v.substring(prefix.length).trim().trimStart(':', '-', '–').trim().trimEnd('.').ifBlank { null }
    }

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
