package app.munin.recorder

import app.munin.core.model.SourceApp

/** What surface a snapshot was taken on. Only [REEL_PLAYER] is ever capturable. */
enum class Surface {
    REEL_PLAYER,
    DENIED_CHAT,
    DENIED_COMMENTS,
    DENIED_STORY,
    DENIED_FEED,
    UNKNOWN,
}

/**
 * Fail-closed-by-construction surface gate.
 *
 * The 2026-07-07 leak happened because capture trusted a single positive signal: "any `clips_*`
 * view-id exists" ⇒ reel. But Instagram reuses those same `clips_*` player widgets to render a
 * **shared reel inside a DM thread**, so a private chat satisfied the gate and a message body was
 * scraped as a "caption".
 *
 * This classifier removes that trust. It evaluates in a fixed order where the **negative gates run
 * first and win over any positive signal**:
 *
 *  1. comment-sheet markers  → [Surface.DENIED_COMMENTS]
 *  2. chat/DM/inbox markers   → [Surface.DENIED_CHAT]
 *  3. story-viewer markers    → [Surface.DENIED_STORY]
 *  4. chat *value-shape*       → [Surface.DENIED_CHAT]   (a status node, a chat time, two name: text lines)
 *  5. feed markers            → [Surface.DENIED_FEED]
 *  6. positive player proof    → [Surface.REEL_PLAYER]
 *  7. anything else           → [Surface.UNKNOWN]        (default deny)
 *
 * Because 1–5 run before 6, a tree that contains BOTH a full player fingerprint AND a chat marker is
 * denied — the leak is impossible by construction, regardless of whether the exact `clips_*` ids we
 * guessed are correct. Max strictness (user-chosen): deny on any ambiguity; missing a borderline real
 * reel (false-negative) is acceptable, leaking a private surface is not.
 *
 * This is part of the capture SPI (public in `:recorder`) so the service AND every adapter enforce
 * the SAME gate — one source of truth. Pure over the harvested [NodeField]s → unit-testable with
 * fixtures, no device. Total: never throws; unrecognised structure falls through to [Surface.UNKNOWN].
 */
object SurfaceClassifier {
    fun classify(snapshot: CaptureSnapshot): Surface = classify(snapshot.fields, snapshot.sourceApp)

    /**
     * [sourceApp] scopes the rules that belong to one app: Instagram's story ids are not applied to
     * YouTube, and YouTube's comment-box phrases are not applied to Instagram, whose player shows a
     * resting comment field. A caller that does not know the app passes null and gets every rule.
     */
    fun classify(
        fields: List<NodeField>,
        sourceApp: SourceApp? = null,
    ): Surface {
        if (fields.isEmpty()) return Surface.UNKNOWN

        if (fields.anyIdContains(COMMENT_ID_FRAGMENTS)) return Surface.DENIED_COMMENTS
        if (fields.anyIdContains(CHAT_ID_FRAGMENTS)) return Surface.DENIED_CHAT
        val storyIds = sourceApp != SourceApp.YOUTUBE_SHORTS && fields.anyIdContains(STORY_ID_FRAGMENTS)
        if (storyIds || fields.anyValueMatches(::looksLikeStory)) return Surface.DENIED_STORY
        // One "name: text" line is an ordinary caption ("Sam: see you there"); two are a conversation.
        val messageLines = fields.count { field -> field.value?.let(::isNameColonLine) == true }
        if (fields.anyValueMatches(::looksLikeChat) || messageLines >= 2) return Surface.DENIED_CHAT
        if (fields.anyIdContains(FEED_ID_FRAGMENTS)) return Surface.DENIED_FEED

        // YouTube surfaces are recognised by content-description text (ids are null on YT). The
        // negative gates run first here too: a comments sheet or the regular watch page (which
        // reuses player-ish widgets) is denied before any positive Shorts proof is considered, so
        // the SAME deny-first discipline holds across both apps — one gate, not IG-only.
        // The comment-box phrases are YouTube's. Instagram's reel player shows a resting "Add a comment…"
        // field, so on an Instagram screen they apply only if a Shorts player is somehow on it too.
        val shortsPlayerShown = fields.anyIdContains(YT_PLAYER_ID_FRAGMENTS)
        val youTubeRules = sourceApp != SourceApp.INSTAGRAM_REELS || shortsPlayerShown
        if (youTubeRules && fields.anyValueMatches(::looksLikeYouTubeComments)) return Surface.DENIED_COMMENTS
        // The nav bar ("Home", "Shorts", "Subscriptions") sits beside every Short on the Shorts tab, so
        // the browse labels mean a browse surface only when no Shorts player is on screen.
        if (!shortsPlayerShown && fields.anyValueMatches(::looksLikeYouTubeFeed)) return Surface.DENIED_FEED
        // Locale-independent compose-box deny. The English hint lists above fail OPEN in
        // every other language — which only became reachable once the Shorts allow-gate stopped being
        // English-locked, because before that a non-English phone captured nothing at all and so could
        // leak nothing. A class name is identical in every locale, so an open comment sheet is denied
        // on a Hindi phone exactly as on an English one.
        //
        // Scoped to YouTube by its own resource id, NOT applied to every app: Instagram's reel player
        // can legitimately show a visible inline "Add a comment…" field, so an unscoped text-input deny
        // would reject every IG reel and silently kill the one capture path already proven on-device.
        if (fields.anyIdContains(YT_PLAYER_ID_FRAGMENTS) && YouTubeSignals.hasTextInput(fields)) {
            return Surface.DENIED_COMMENTS
        }

        if (isReelPlayer(fields) || isYouTubeShortsPlayer(fields)) return Surface.REEL_PLAYER
        return Surface.UNKNOWN
    }

    /**
     * True if [value] has the shape of a private message or chat line, so adapters never take it as a
     * caption or music line: a chat status, a trailing chat time, or a message from a username
     * ("friendone: see you later"). A capitalised or multi-word lead-in ("Ingredients: …",
     * "Plot twist: …", "Chef John: …") reads as a caption, not a username.
     */
    fun isChatShaped(value: String): Boolean = looksLikeChat(value) || isUsernameMessage(value.trim())

    /**
     * Positive proof of a full-screen Reels PLAYER. Requires a clips media/video container AND the
     * clips author component — BOTH proven present + visible on the real player (on-device diagnostic
     * dump, 2026-07-12). The "Reel by …" boundary desc is accepted as an ALTERNATIVE author signal
     * (older IG builds expose it) but is no longer required, since it is not reliably present on every
     * build and the deny-first gates already handle the shared-reel-in-DM case.
     */
    private fun isReelPlayer(fields: List<NodeField>): Boolean {
        val hasPlayerContainer = fields.anyIdContains(PLAYER_CONTAINER_FRAGMENTS)
        val hasAuthorComponent = fields.anyIdContains(PLAYER_AUTHOR_FRAGMENTS)
        val hasReelByDesc =
            fields.any { it.contentDesc?.trimStart()?.startsWith(REEL_BY_PREFIX, ignoreCase = true) == true }
        return hasPlayerContainer && (hasAuthorComponent || hasReelByDesc)
    }

    /**
     * Positive proof of the YouTube Shorts PLAYER. YouTube exposes almost no view-ids, so the meaning
     * lives in content-description text: the Shorts player carries the `reel_progress_bar`
     * id AND a "Go to channel …" description. BOTH are required — either alone appears on the regular
     * watch page / a channel page, so an OR gate would leak those. Mirrors the YouTubeShortsAdapter's
     * inline gate so the classifier and the adapter agree (one source of truth).
     */
    private fun isYouTubeShortsPlayer(fields: List<NodeField>): Boolean {
        val hasProgress = fields.anyIdContains(YT_PLAYER_ID_FRAGMENTS)
        // Locale-independent: an @handle or ANY known localized "go to channel" lead-in.
        // Requiring the literal English string made this a hard language lock — on a non-English phone
        // the player was never recognized and nothing was ever captured. Still TWO signals, so the
        // precision that keeps the watch page and channel page out is unchanged.
        val hasChannelDesc = fields.any { f -> YouTubeSignals.isChannelReference(f.contentDesc ?: f.value) }
        return hasProgress && hasChannelDesc
    }

    private fun looksLikeYouTubeComments(value: String): Boolean {
        val v = value.trim()
        return YT_COMMENT_HINTS.any { v.contains(it, ignoreCase = true) }
    }

    private fun looksLikeYouTubeFeed(value: String): Boolean {
        val v = value.trim()
        return YT_FEED_HINTS.any { v.equals(it, ignoreCase = true) }
    }

    // --- value-shape detectors (chat/story text signatures, id-independent) ---

    /**
     * A single node that marks a chat on its own: a status that is the whole of a short node ("Seen",
     * "Seen 2h ago", "Typing…", "You sent a reel"), or a line ending in a chat time ("· 5m"). A status
     * word inside a caption ("The best pasta I've ever seen") is not a status.
     */
    private fun looksLikeChat(value: String): Boolean {
        val v = value.trim()
        if (v.isEmpty()) return false
        if (v.length <= STATUS_NODE_MAX && CHAT_STATUS_NODE.matches(v)) return true
        return RELATIVE_TIME_END.containsMatchIn(v)
    }

    /**
     * A "<handle>: <body>" chat line — but NOT a hook caption. The old rule
     * (`^.{1,40}: .+`) matched extremely common Reels/Shorts hook captions — "POV: he finally
     * proposed", "Recipe: 3-ingredient pasta", "Day 5: leg workout", "Tutorial: how to…" — and denied
     * the whole surface as chat, so the app captured NOTHING on a large fraction of legitimate reels.
     *
     * A real DM prefix is a username/display-name (handle chars only, no interior spaces beyond a
     * display name), whereas a hook prefix is a common English lead-in word. We keep the deny only when
     * the prefix is handle-shaped AND is not one of those caption-hook words — so a private message body
     * is still caught, but a hook caption is not. (A DM tree also trips the id-based CHAT_ID_FRAGMENTS
     * gate and the CHAT_VALUE_HINTS "sent/seen/delivered" gate, which are the primary lines of defense;
     * this value-shape rule is a secondary net that must not over-fire.)
     */
    private fun isNameColonLine(value: String): Boolean {
        val match = HANDLE_COLON_TEXT.find(value.trim()) ?: return false
        val prefix = match.groupValues[1].trim().lowercase()
        // Reject the whole phrase OR its first token as a hook word — so "Day 5", "Part 3", "Week 4",
        // "Step 2" (hook word + number) are all recognised as captions, not chat handles.
        if (prefix in CAPTION_HOOK_PREFIXES) return false
        val firstToken = prefix.substringBefore(' ')
        if (firstToken in CAPTION_HOOK_PREFIXES) return false
        return true
    }

    /**
     * One name: text line, as a caption candidate. A lone line no longer refuses a screen (a caption
     * like "Sam: see you there" is ordinary), so as a candidate it is rejected only when the name has
     * the shape of a username: a single lower-case token such as `friendone` or `rahul_99`.
     */
    private fun isUsernameMessage(value: String): Boolean {
        if (!isNameColonLine(value)) return false
        val name = HANDLE_COLON_TEXT.find(value)?.groupValues?.get(1) ?: return false
        return USERNAME_TOKEN.matches(name)
    }

    /** The story surfaces' own wording ("name's story, 1 of 27"), not any mention of a story. */
    private fun looksLikeStory(value: String): Boolean {
        val v = value.trim()
        if (STORY_VIEWER_DESC.containsMatchIn(v)) return true
        return v.trimEnd('.', '…', ' ').lowercase() in STORY_WHOLE_NODES
    }

    // --- helpers ---

    private fun List<NodeField>.anyIdContains(fragments: List<String>): Boolean =
        any { field ->
            val suffix = field.viewId?.substringAfterLast('/')?.lowercase() ?: return@any false
            fragments.any { suffix.contains(it) }
        }

    private fun List<NodeField>.anyValueMatches(pred: (String) -> Boolean): Boolean =
        any { field -> field.value?.let(pred) == true }

    // --- marker vocabularies ---
    // Fragments are matched with `contains` against the lower-cased id suffix so naming variants
    // (e.g. `direct_thread_toolbar`) are caught. Deliberately EXCLUDES `comment_count` /
    // `comment_number` (legitimate reel affordances) — only the comment *sheet* markers appear here.

    private val COMMENT_ID_FRAGMENTS =
        listOf("comment_thread", "comment_composer", "comment_bar", "comment_list", "row_comment", "comment_sheet")

    // Deny ONLY on ids that appear when a chat is actually OPEN — proven on-device (diagnostic dump
    // 2026-07-12): a DM thread shows `direct_thread` + `message_composer` (visible); the DM inbox shows
    // `inbox_refreshable_thread_list`. Deliberately EXCLUDES the always-on-screen bottom-nav chrome —
    // `direct_tab` (the Direct nav icon) and `direct_share_button` (a reel's share-to-DM button) — which
    // are visible on EVERY reel frame. The old bare `direct_` / `inbox` fragments matched that chrome
    // and denied every reel as chat (capture never fired). Visibility-scoped harvest already removes the
    // offscreen inbox list; these markers are the second, independent line.
    private val CHAT_ID_FRAGMENTS =
        listOf(
            "direct_thread", "direct_inbox", "thread_title", "message_list",
            "row_message", "row_inbox", "message_composer", "thread_message", "reply_",
            "inbox_refreshable_thread_list", "inbox_thread", "message_composer_edit_text",
        )

    private val STORY_ID_FRAGMENTS =
        listOf("reel_viewer", "stories_tray", "story_viewer", "reel_tray", "story_")

    private val FEED_ID_FRAGMENTS =
        listOf("row_feed", "feed_timeline", "main_feed")

    private val PLAYER_CONTAINER_FRAGMENTS =
        listOf("clips_video_container", "clips_media_component", "clips_single_media_component", "clips_viewer")

    /** Author component of the clips player — proven present + visible on the real reel (2026-07-12). */
    private val PLAYER_AUTHOR_FRAGMENTS =
        listOf("clips_author_username", "clips_author_info_component", "clips_author")

    private const val REEL_BY_PREFIX = "Reel by"

    // --- YouTube Shorts vocabulary (content-description based; ids are mostly null on YT) ---

    /** Shorts player id fragment. Present on the Shorts player, absent on the watch page. */
    private val YT_PLAYER_ID_FRAGMENTS = listOf("reel_progress_bar")

    // The comments SHEET being open on YouTube — deny. Deliberately EXCLUDES button labels that
    // appear on the reel itself ("View comments" / "Top comments" / a "808 comments" count), which
    // are legitimate player affordances (mirrors the IG `comment_count` exclusion). Only the compose
    // box + reply affordances, which appear when the sheet is actually OPEN, deny here.
    private val YT_COMMENT_HINTS =
        listOf("Comments are turned off", "Add a comment", "Reply to", "Comment as ")

    /** Home/search/subscriptions chrome — the browse surfaces, not the Shorts player. */
    private val YT_FEED_HINTS =
        listOf("Search YouTube", "Trending", "Subscriptions", "Your videos", "Watch later")

    /** A chat status is short: the status, perhaps who saw it and when. */
    private const val STATUS_NODE_MAX = 32

    private const val NAME_CHARS = """[\p{L}\p{M}\p{N}._]"""

    /**
     * A node that is a chat status and nothing else: "Seen", "Seen by sam", "Seen 2h ago", "Sent",
     * "Delivered!", "Typing…", "Active now", "Active 5m ago", "Message…", "Send message",
     * "You sent a reel", "sam replied to you".
     */
    private val CHAT_STATUS_NODE =
        Regex(
            """(?:seen|sent|delivered|typing|message(?:…|\.\.\.)|send message""" +
                """|active now|active \p{N}+\s?[mhd] ago""" +
                """|(?:you )?sent (?:you )?(?:a|an) [\p{L}\p{M}]+(?: [\p{L}\p{M}]+)?""" +
                """|$NAME_CHARS{1,24} replied to you)""" +
                """(?:\s+(?:by $NAME_CHARS{1,24}|just now|now|yesterday|\p{N}+\s?[smhdw](?: ago)?))?""" +
                """[\s.!…·]*""",
            RegexOption.IGNORE_CASE,
        )

    /** The story viewer's and the story tray's descriptions. */
    private val STORY_VIEWER_DESC =
        Regex("""['’]s story,\s*(?:\p{N}+ of \p{N}+|unseen|seen)""", RegexOption.IGNORE_CASE)

    /** Story labels that are a whole node on the story surfaces. */
    private val STORY_WHOLE_NODES = setOf("your story", "add to your story")

    /**
     * "friendone: sent a reel" / "Sam: see you…" — a HANDLE-shaped prefix (handle chars, optionally
     * a two-word display name) followed by ": " and a body. Handle-shaped so a hook caption like
     * "POV: he proposed" is NOT matched by shape alone; the hook-word exclusion below catches the rest.
     * Unicode letter classes, not `\w`, so a phone and a JVM test read a Hindi name the same way.
     */
    private val HANDLE_COLON_TEXT = Regex("""^([\p{L}\p{M}\p{N}_]$NAME_CHARS{0,28}(?: $NAME_CHARS{1,28})?): .+""")

    /** A username: one lower-case token of letters, digits, dots and underscores. */
    private val USERNAME_TOKEN = Regex("""[\p{Ll}\p{N}._]*\p{Ll}[\p{Ll}\p{N}._]*""")

    /**
     * Common short-form caption LEAD-IN words that legitimately precede a colon in a reel caption.
     * These must never be treated as a chat handle. Lower-cased for comparison.
     */
    private val CAPTION_HOOK_PREFIXES =
        setOf(
            "pov", "recipe", "tutorial", "day", "tip", "tips", "storytime", "story time", "story",
            "part", "step", "steps", "how to", "howto", "watch", "note", "warning", "fact", "facts",
            "reminder", "update", "new", "hack", "hacks", "diy", "outfit", "grwm", "before", "after",
            "q", "a", "question", "answer", "week", "workout", "meal", "breakfast", "lunch", "dinner",
            "ingredients", "ingredient", "method", "instructions", "directions", "serves", "prep", "result",
            "results", "verdict", "rating", "spoiler", "price", "location", "song", "music", "audio",
            "credit", "credits", "goal", "goals", "mood", "level", "round", "episode", "ep", "chapter",
            "lesson", "rule", "myth", "truth", "plot twist", "fun fact", "pro tip", "life hack",
            "receta", "ingredientes", "paso", "pasos", "consejo", "consejos", "truco", "nota", "parte", "día",
        )

    /** A trailing relative-time token that is part of a CHAT/inbox timestamp — requires a leading
     *  separator ("· 5m", ", 2h") so it does NOT deny real captions that merely end in a duration or
     *  distance ("watch till the end 3s", "link expires in 2w"). The "now" arm already
     *  required a separator. */
    private val RELATIVE_TIME_END = Regex("""[·,]\s*\p{N}+\s?[smhdwy]$|[·,]\s*now$""")
}
