package app.munin.recorder.adapters

import app.munin.core.model.SourceApp
import app.munin.recorder.AdapterManifest
import app.munin.recorder.CaptureAdapter
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.ReelKey
import app.munin.recorder.ReelObservation
import app.munin.recorder.Surface
import app.munin.recorder.SurfaceClassifier
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Instagram Reels adapter. **Fail-closed privacy, defense-in-depth:** it enforces the SAME
 * [SurfaceClassifier] gate the service does, so it emits an observation ONLY on an unambiguous
 * full-screen Reels **player** with no chat/comment/story markers. Home feed, Stories, DMs (incl. a
 * shared reel INSIDE a DM), the comment sheet, Explore, profile → `null` → nothing captured.
 *
 * It never free-scrapes text: caption/music candidates that have the shape of a private message
 * (name: text / trailing relative-time / chat status word) are rejected, and if one still slips
 * through it sets [ReelObservation.isSensitive] so the pipeline drops it. Reels only, by design:
 * Stories and DMs are never in scope.
 */
@Singleton
class InstagramReelsAdapter
    @Inject
    constructor() : CaptureAdapter {
        override val manifest =
            AdapterManifest(
                id = "instagram-reels",
                version = 2,
                supportedApps = setOf(SourceApp.INSTAGRAM_REELS),
            )

        override fun supports(sourceApp: SourceApp): Boolean = sourceApp == SourceApp.INSTAGRAM_REELS

        override fun observe(snapshot: CaptureSnapshot): ReelObservation? {
            // Fail-closed gate (same rule as the service — one source of truth). Not a proven Reels
            // player ⇒ capture nothing. A shared reel in a DM has clips_* AND chat markers ⇒ DENIED.
            if (SurfaceClassifier.classify(snapshot) != Surface.REEL_PLAYER) return null

            val creator =
                (
                    snapshot.byViewIdSuffix(ID_AUTHOR)?.value?.trim()?.ifBlank { null }
                        ?: creatorFromReelBy(snapshot)
                )?.let(::sanitizeCreator)
            val caption = extractCaption(snapshot, creator)

            // Nothing identifying at all ⇒ not a useful capture.
            if (creator == null && caption == null) return null

            // Backstop: if a kept candidate still looks like a private message, flag sensitive so the
            // service's `observation.isSensitive` check drops it. The previously-dead field, now live.
            val sensitive =
                (caption != null && SurfaceClassifier.isChatShaped(caption)) ||
                    (creator != null && SurfaceClassifier.isChatShaped(creator))

            // Identity for boundary detection is derived from the STABLE creator + a NORMALIZED
            // caption (volatile relative-time / "more" churn stripped) so the same reel keeps one key
            // instead of minting a new key on every metadata tick (the phantom-reels defect).
            val boundaryKey = ReelKey.ofNormalized(creator, caption)

            return ReelObservation(
                sourceApp = SourceApp.INSTAGRAM_REELS,
                sessionId = snapshot.sessionId,
                atMs = snapshot.timestampMs,
                creatorHandle = creator,
                caption = caption,
                likeCount = parseCount(snapshot.byViewIdSuffix(ID_LIKE_COUNT)?.value),
                commentCount = parseCount(snapshot.byViewIdSuffix(ID_COMMENT_COUNT)?.value),
                saveCount = parseCount(snapshot.byViewIdSuffix(ID_SAVE_COUNT)?.value),
                repostCount = parseCount(snapshot.byViewIdSuffix(ID_REPOST_COUNT)?.value),
                music = extractMusic(snapshot),
                isBoundary = boundaryKey != null,
                boundaryKey = boundaryKey,
                isSensitive = sensitive,
            )
        }

        /**
         * A real creator handle is a single username. Instagram's "liked by" / collaborator lines
         * ("<user> and 4 others", "<user> and <user>") are NOT the creator — reject them so
         * the creator field never stores a social-proof line. A genuine handle has no spaces.
         */
        private fun sanitizeCreator(raw: String): String? {
            val c = raw.trim()
            if (c.isBlank()) return null
            if (LIKED_BY_LINE.containsMatchIn(c)) return null // "<user> and N others" / "<user> and <user>"
            // Handles contain NO whitespace of any kind. Rejecting only ASCII ' ' let a social-proof
            // line joined with a non-breaking space (U+00A0/U+202F, common in localized/RTL renders)
            // through as the creator; reject any Unicode whitespace.
            if (c.any { it.isWhitespace() }) return null
            return c
        }

        /** Creator from the stable "Reel by <creator>. Double tap …" boundary desc (fallback). */
        private fun creatorFromReelBy(snapshot: CaptureSnapshot): String? =
            snapshot.fields
                .mapNotNull { it.contentDesc?.trim() }
                .firstOrNull { it.startsWith(REEL_BY_PREFIX, ignoreCase = true) }
                ?.let { REEL_BY_CREATOR.find(it)?.groupValues?.getOrNull(1) }
                ?.trim()
                ?.ifBlank { null }

        /**
         * Caption = the longest id-less free-text node that isn't the creator, music, a UI control,
         * the boundary desc — **or anything shaped like a private message.** The chat-shape rejection
         * is the same rule the surface gate uses, so a message body can never become a "caption".
         *
         * Also rejects Instagram's non-caption chrome that would otherwise win "longest text" on a real
         * reel (found on a real device): the social-proof line ("<user> liked this reel"), UI controls
         * ("See more", "Create a reel", "Slide down to lock 2x speed"), and internal ad-component debug
         * strings ("Test ClipsSingleImageAdsComponent"). These are the player's shell, not the content.
         */
        private fun extractCaption(
            snapshot: CaptureSnapshot,
            creator: String?,
        ): String? =
            snapshot.fields
                .filter { it.viewId == null }
                .mapNotNull { it.value?.trim() }
                .filter { it.length >= MIN_CAPTION_LEN }
                .filterNot { it == creator || it in UI_NOISE }
                .filterNot { it.startsWith("Reel by") }
                .filterNot { it.contains(" · ") } // the music/audio line, extracted separately
                .filterNot { SurfaceClassifier.isChatShaped(it) } // never a DM/message body
                .filterNot { isNonCaptionChrome(it) } // social-proof / UI controls / ad debug strings
                .maxByOrNull { it.length }

        /**
         * Instagram player chrome that is NOT the reel's caption — social-proof lines, UI controls, and
         * internal ad/component debug strings. Rejecting these is what keeps "<user> liked this reel" or
         * "See more" from being stored as the memory's summary.
         */
        private fun isNonCaptionChrome(text: String): Boolean {
            val t = text.trim()
            if (t in UI_CONTROL_TEXT) return true
            if (SOCIAL_PROOF.containsMatchIn(t)) return true // "<user> liked this reel", "liked by …"
            if (AD_COMPONENT_DEBUG.containsMatchIn(t)) return true // "Test ClipsSingleImageAdsComponent"
            if (t.startsWith("Slide down", ignoreCase = true)) return true // playback hint overlay
            return false
        }

        private fun extractMusic(snapshot: CaptureSnapshot): String? =
            snapshot.fields
                .mapNotNull { it.contentDesc?.trim() }
                .firstOrNull {
                    it.contains(" · ") && !it.startsWith("Reel by") && !SurfaceClassifier.isChatShaped(it)
                }

        /** Parse a like/comment count from noisy strings like "Like number is 535" or "1,534". */
        private fun parseCount(raw: String?): Int? {
            raw ?: return null
            val digits = raw.replace(",", "").filter { it.isDigit() }
            return digits.toIntOrNull()
        }

        private companion object {
            const val ID_AUTHOR = "clips_author_username"
            const val ID_LIKE_COUNT = "like_count"
            const val ID_COMMENT_COUNT = "comment_count"
            const val ID_SAVE_COUNT = "save_count"
            const val ID_REPOST_COUNT = "repost_count"
            const val MIN_CAPTION_LEN = 6
            const val REEL_BY_PREFIX = "Reel by"
            val UI_NOISE = setOf("Follow", "Like", "Comment", "Share", "Save", "More", "Audio", "Reels", "Friends")
            val REEL_BY_CREATOR = Regex("""Reel by (.+?)\.\s""")

            // Player chrome that must never become a caption (found on a real device). Full-string UI
            // controls; longer/variable strings are matched by the regexes below.
            val UI_CONTROL_TEXT =
                setOf(
                    "See more",
                    "Create a reel",
                    "Original audio",
                    "View insights",
                    "Add a comment…",
                    "Send message",
                )

            // Social-proof / relational chrome that is never the reel's own caption. Generalised so we
            // don't whack-a-mole every verb: a "<user> <social-verb>[…]:" line (liked / commented /
            // replied / shared / mentioned / tagged / followed / started following) is chrome, as are
            // "<user> and N others", "Followed by <user>", "<user> shared a note", "Suggested for you",
            // "Sponsored", and the bare "Repost" label.
            val SOCIAL_PROOF =
                Regex(
                    """(?i)\bliked (this reel|by)\b""" +
                        """|\band \d+ others?\b""" +
                        """|\bfollowed by\b""" +
                        """|\bshared a note\b""" +
                        """|^\s*[\w._]+ (liked|commented|replied|shared|mentioned|tagged|reposted)\b""" +
                        """|\b(started following|follows you)\b""" +
                        """|^suggested for you$""" +
                        """|^sponsored$""" +
                        """|^repost$""",
                )

            // Instagram internal ad/component debug strings that leak as text on ad reels.
            val AD_COMPONENT_DEBUG = Regex("""(?i)\bTest\s+Clips\w*Component\b|AdsComponent""")

            // A creator value that is actually a "liked by"/collaborator line, not a single handle.
            val LIKED_BY_LINE = Regex("""(?i)\band (\d+ others?|[\w._]+)$""")
        }
    }
