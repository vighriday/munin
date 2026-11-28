package app.munin.recorder.adapters

import app.munin.core.model.SourceApp
import app.munin.recorder.AdapterManifest
import app.munin.recorder.CaptureAdapter
import app.munin.recorder.CaptureSnapshot
import app.munin.recorder.ReelKey
import app.munin.recorder.ReelObservation
import app.munin.recorder.Surface
import app.munin.recorder.SurfaceClassifier
import app.munin.recorder.YouTubeSignals
import javax.inject.Inject
import javax.inject.Singleton

/**
 * YouTube Shorts adapter. On YouTube the accessibility view-ids are mostly `null`, so the meaning
 * lives in **content-description text**, which we parse (patterns verified on a real device). It
 * emits ONLY on the Shorts **player** — recognized by the `reel_progress_bar` id plus a
 * "Go to channel …" description. Regular videos, search, comments, home → no match → capture nothing.
 */
@Singleton
class YouTubeShortsAdapter
    @Inject
    constructor() : CaptureAdapter {
        override val manifest =
            AdapterManifest(
                id = "youtube-shorts",
                version = 1,
                supportedApps = setOf(SourceApp.YOUTUBE_SHORTS),
            )

        override fun supports(sourceApp: SourceApp): Boolean = sourceApp == SourceApp.YOUTUBE_SHORTS

        override fun observe(snapshot: CaptureSnapshot): ReelObservation? {
            // Defense-in-depth: re-run the SAME central SurfaceClassifier the service ran, so the
            // adapter and the service enforce one gate (matches InstagramReelsAdapter). A YouTube
            // comments sheet / watch page / home is denied here even if it somehow reached us.
            if (SurfaceClassifier.classify(snapshot) != Surface.REEL_PLAYER) return null

            // Locale-independent channel reference: an @handle or any known localized
            // lead-in. Matching only the English "Go to channel " meant a non-English phone produced
            // NO observation at all, in a method whose gate is otherwise language-agnostic.
            // The most certain reference wins (a lead-in, then a bare handle), so an @mention drawn above
            // the channel button never becomes the creator.
            val channelDesc = YouTubeSignals.channelReferenceIn(snapshot.fields.mapNotNull { it.value })
            // Redundant with the classifier's Shorts-player proof, but kept as a local invariant:
            // the Shorts PLAYER requires BOTH the reel_progress_bar AND a channel reference.
            if (!snapshot.hasAnyViewId(ID_PROGRESS) || channelDesc == null) return null

            val creator = YouTubeSignals.creatorFrom(channelDesc)
            val caption = extractCaption(snapshot, creator)
            // Normalize the caption before hashing so a Short's mutating content-description ("…more"
            // expansion, relative-time churn) doesn't mint a new boundary key on every tick and split
            // one Short into phantom reels — the same fix IG already had.
            val boundaryKey = ReelKey.ofNormalized(creator, caption)
            if (creator == null && caption == null) return null

            val progress = extractProgress(snapshot)
            return ReelObservation(
                sourceApp = SourceApp.YOUTUBE_SHORTS,
                sessionId = snapshot.sessionId,
                atMs = snapshot.timestampMs,
                creatorHandle = creator,
                caption = caption,
                likeCount = parseLikes(snapshot),
                commentCount = parseComments(snapshot),
                isBoundary = boundaryKey != null,
                boundaryKey = boundaryKey,
                watchedSeconds = progress?.first,
                totalSeconds = progress?.second,
            )
        }

        /**
         * Caption = a descriptive text node that isn't a control, a channel reference, a readout or a
         * known UI label. Controls are rejected by class (a Button in any language), readouts by shape.
         * This is still "the longest remaining text", so what keeps a menu or a comment sheet opened
         * later from becoming the caption is the caption lock in [app.munin.recorder.ReelIdentityTracker].
         */
        private fun extractCaption(
            snapshot: CaptureSnapshot,
            creator: String?,
        ): String? =
            snapshot.fields
                .filterNot { it.className?.contains(BUTTON_CLASS, ignoreCase = true) == true }
                // The progress bar's own label ("Video progress", in the phone's language) is chrome.
                .filterNot { it.viewId?.substringAfterLast('/') == ID_PROGRESS }
                .mapNotNull { it.value?.trim() }
                .filter { it.length >= MIN_CAPTION_LEN }
                // Locale-independent chrome rejection: a channel reference in ANY language, and the
                // creator itself, are never the caption. A caption that merely mentions an @handle is
                // not a channel reference and is kept.
                .filterNot { YouTubeSignals.isChannelReference(it) }
                .filterNot { it.startsWith("Subscribe") }
                .filterNot { it.startsWith("like this video") || it.startsWith("View ") }
                .filterNot { it == creator || it in UI_NOISE }
                // Playback progress is a duration readout in every language — reject by shape.
                .filterNot { DURATION_SHAPED.matches(it) || isPlaybackReadout(it) }
                .filterNot { SurfaceClassifier.isChatShaped(it) } // never a comment/message body
                .maxByOrNull { it.length }

        /**
         * A spoken playback position in any language: "0 minutes 1 second of 0 minutes 32 seconds",
         * "0 minutos 1 segundo de 0 minutos 32 segundos", "0 मिनट 1 सेकंड में से 0 मिनट 32 सेकंड".
         * Number-and-unit pairs joined by at most two short words, with a unit that repeats.
         */
        private fun isPlaybackReadout(text: String): Boolean {
            val pairs = NUMBER_UNIT.findAll(text).toList()
            if (pairs.size < 2) return false
            val joiners = NUMBER_UNIT.replace(text, " ").split(WHITESPACE).filter { it.isNotBlank() }
            if (joiners.size > MAX_JOINERS || joiners.any { it.length > MAX_JOINER_LEN }) return false
            val units = pairs.map { it.groupValues[2].lowercase() }
            return units.indices.any { i ->
                (i + 1 until units.size).any { j -> units[i].startsWith(units[j]) || units[j].startsWith(units[i]) }
            }
        }

        private fun parseLikes(snapshot: CaptureSnapshot): Int? {
            val desc = snapshot.byValuePrefix(LIKE_PREFIX)?.value ?: return null
            // "like this video along with 650 other people"
            return LIKE_NUM.find(desc)?.groupValues?.getOrNull(1)?.replace(",", "")?.toIntOrNull()
        }

        private fun parseComments(snapshot: CaptureSnapshot): Int? {
            // Locate the node by the "View N comment(s)" shape, not a bare "View " prefix:
            // "View " also leads "View insights" / "View replies" / "View product", so matching the full
            // count phrase avoids parsing a wrong node's number.
            val desc =
                snapshot.fields.mapNotNull { it.value }.firstOrNull { COMMENT_NUM.containsMatchIn(it) }
                    ?: return null
            return COMMENT_NUM.find(desc)?.groupValues?.getOrNull(1)?.replace(",", "")?.toIntOrNull()
        }

        /** Parse "0 minutes 5 seconds of 0 minutes 32 seconds" (or "1 second of") → (watchedSecs, totalSecs). */
        private fun extractProgress(snapshot: CaptureSnapshot): Pair<Int, Int>? {
            val desc =
                snapshot.fields
                    .mapNotNull { it.value }
                    .firstOrNull { it.contains(" of ") && SEC_RE.containsMatchIn(it) }
                    ?: return null
            val parts = desc.split(" of ")
            if (parts.size != 2) return null
            val watched = toSeconds(parts[0]) ?: return null
            val total = toSeconds(parts[1]) ?: return null
            return watched to total
        }

        private fun toSeconds(text: String): Int? {
            // Track match success explicitly instead of inferring from a literal '0' glyph: null only
            // when NEITHER minutes nor seconds parse; a legitimate 0 (e.g. "0 seconds") returns 0.
            val mins = MIN_RE.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val secs = SEC_RE.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (mins == null && secs == null) return null
            return (mins ?: 0) * 60 + (secs ?: 0)
        }

        private companion object {
            const val ID_PROGRESS = "reel_progress_bar"
            const val LIKE_PREFIX = "like this video"

            /** A bare timecode/duration readout ("0:15", "1:02 / 0:59") — chrome in every language. */
            val DURATION_SHAPED = Regex("""[\p{N}:.\s/–-]{3,}""")
            val NUMBER_UNIT = Regex("""(\p{N}+)\s*([\p{L}\p{M}]+)""")
            val WHITESPACE = Regex("""\s+""")
            const val MAX_JOINERS = 2
            const val MAX_JOINER_LEN = 8
            const val BUTTON_CLASS = "Button"
            const val MIN_CAPTION_LEN = 6
            val LIKE_NUM = Regex("""along with ([\p{Nd},]+)""")
            val COMMENT_NUM = Regex("""View ([\p{Nd},]+) comment""")
            val MIN_RE = Regex("""(\p{Nd}+)\s*minute""")
            val SEC_RE = Regex("""(\p{Nd}+)\s*second""")
            val UI_NOISE = setOf("Search", "More", "Home", "Shorts", "Create", "Subscriptions", "You", "Remix")
        }
    }
