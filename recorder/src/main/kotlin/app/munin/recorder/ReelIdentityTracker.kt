package app.munin.recorder

import app.munin.core.model.SourceApp

/**
 * Decides which reel each player reading belongs to, and what that reel's caption is.
 *
 * Text alone cannot do this. Reels with no caption all look like their creator, a series can share
 * its opening line, and anything drawn over the player (a comment sheet on a phone in another
 * language, a menu, a description panel) can be the longest text on screen. Keying a reel by its
 * text merged the first two and split the third into a new "reel" whose caption was someone else's.
 *
 * So identity comes from movement, and text only describes the reel:
 *  - A new reel starts when the pager settles on another page, when the creator changes, or, after a
 *    swipe or a spell away from the player, when the reading no longer matches the open reel.
 *    Without page numbers, a swipe that lands on the same creator with no caption on either side
 *    counts as a new reel: two reels must never be merged, and at worst a snap-back is split.
 *  - Readings taken during a swipe (a scroll that reports no single settled page) are not read for
 *    identity at all: the screen can hold parts of two reels.
 *  - **Caption lock.** A reel's caption may be set or replaced only in its first [captionLockMs].
 *    After that it may only grow into a longer text that starts with it (the user revealing the rest
 *    behind "… more"). Nothing drawn over the player can change the caption or the reel.
 *
 * Each reel gets an instance id ([ReelObservation.reelId]) that the Segmenter uses to tell readings
 * of the open reel from a different one, and a fingerprint ([ReelObservation.boundaryKey]) that
 * later watches of the same content collapse onto. A reel known only by its creator gets no
 * fingerprint, so it never merges with any other watch.
 *
 * Pure and single-threaded: the capture consumer owns it.
 */
class ReelIdentityTracker(
    private val captionLockMs: Long = CAPTION_LOCK_MS,
) {
    private var current: Reel? = null
    private var serial = 0L

    /** True once the pager has reported a settled page this sitting: from then on, pages decide. */
    private var pagesReported = false

    /** A swipe happened that no reading has settled yet. */
    private var swiped = false

    /** The player left the screen since the last reading that was read. */
    private var away = false

    /** Fingerprints of recently settled pages, so a swipe back to a page is recognised as that reel. */
    private val pageFingerprints = LinkedHashMap<Int, String?>()

    /** The player left the screen: a refused surface, or something else in front. */
    fun playerLost() {
        if (current != null) away = true
    }

    /** The sitting ended. The next reading starts a new reel whatever it shows. */
    fun reset() {
        current = null
        pagesReported = false
        swiped = false
        away = false
        pageFingerprints.clear()
    }

    /**
     * Whether a reading of [eventType] with [pagerIndex] is a move to another reel in the pager: a
     * settled page, or, while the pager has never reported pages, any scroll.
     */
    fun isPagerMove(
        eventType: A11yEventType,
        pagerIndex: Int?,
    ): Boolean = eventType == A11yEventType.SCROLLED && (pagerIndex != null || !pagesReported)

    /**
     * Whether [observation] shows the reel that is open: the same creator and a matching caption. A
     * reel known only by its creator never counts, since another reel by that creator reads the same.
     */
    fun showsOpenReel(observation: ReelObservation): Boolean {
        val reel = current ?: return false
        if (reel.app != observation.sourceApp) return false
        val creator = observation.creatorHandle?.trim()?.ifBlank { null } ?: return false
        if (reel.creator == null || creatorsDiffer(reel.creator, creator)) return false
        val open = ReelKey.captionCore(reel.caption) ?: return false
        val seen = ReelKey.captionCore(ReelKey.displayCaption(observation.caption)) ?: return false
        return open.startsWith(seen) || seen.startsWith(open)
    }

    /**
     * The reel [observation] belongs to. Returns the observation with the reel's instance id, its
     * fingerprint, and its locked creator and caption; or, for a reading taken mid-swipe, the
     * observation with no identity, so it ends nothing and opens nothing.
     */
    fun identify(
        observation: ReelObservation,
        eventType: A11yEventType,
        pagerIndex: Int?,
    ): ReelObservation {
        if (pagerIndex != null) pagesReported = true
        if (eventType == A11yEventType.SCROLLED && pagerIndex == null) {
            swiped = true
            return observation.copy(isBoundary = false, boundaryKey = null, reelId = null)
        }
        val reading =
            Reading(
                app = observation.sourceApp,
                atMs = observation.atMs,
                creator = observation.creatorHandle?.trim()?.ifBlank { null },
                caption = ReelKey.displayCaption(observation.caption),
                fingerprint = observation.boundaryKey,
                page = pagerIndex,
            )
        val reel = current
        // Once the pager reports pages, a swipe is settled by the page it lands on; a reading taken
        // before that page arrives leaves the swipe pending.
        val swipeSettles = !pagesReported || reading.page != null
        val sameReel = reel != null && isSameReel(reel, reading, swiped && swipeSettles)
        if (swipeSettles) swiped = false
        away = false
        val tracked = if (sameReel) reel!!.also { it.absorb(reading) } else open(reading, previous = reel)
        reading.page?.let { remember(it, tracked.fingerprint) }
        return observation.copy(
            creatorHandle = tracked.creator,
            caption = tracked.caption,
            isBoundary = true,
            boundaryKey = tracked.fingerprint,
            reelId = tracked.id,
        )
    }

    private fun isSameReel(
        reel: Reel,
        reading: Reading,
        afterSwipe: Boolean,
    ): Boolean {
        if (reel.app != reading.app) return false
        if (reading.page != null && reel.page != null) {
            return reading.page == reel.page && !creatorsDiffer(reel.creator, reading.creator)
        }
        if (creatorsDiffer(reel.creator, reading.creator)) return false
        return when {
            afterSwipe -> sameContent(reel, reading, weakIsSame = false)
            away -> sameContent(reel, reading, weakIsSame = true)
            else -> true
        }
    }

    /**
     * Whether a reading after a swipe or a spell away still shows [reel]. Captions match when one
     * starts with the other, so a revealed caption still matches its truncated form. With a caption
     * missing on either side the creator is all there is: after a spell away that is the same reel
     * coming back, after a swipe it is the next reel by the same creator.
     */
    private fun sameContent(
        reel: Reel,
        reading: Reading,
        weakIsSame: Boolean,
    ): Boolean {
        val open = ReelKey.captionCore(reel.caption)
        val seen = ReelKey.captionCore(reading.caption)
        if (open == null || seen == null) return weakIsSame
        return open.startsWith(seen) || seen.startsWith(open)
    }

    private fun open(
        reading: Reading,
        previous: Reel?,
    ): Reel {
        serial++
        val reel =
            Reel(
                id = "reel-${reading.atMs}-$serial",
                app = reading.app,
                startedAtMs = reading.atMs,
                page = reading.page,
                creator = reading.creator,
                caption = reading.caption,
                fingerprint = reading.fingerprint.takeIf { reading.caption != null },
            )
        // The pager moved to another page, yet the reel reads exactly like the one before (a series
        // whose visible caption is cut at the same words). Unless this page is known to be that reel,
        // its fingerprint cannot tell it apart, so it is not used to match it with anything.
        val page = reading.page
        val movedPage = page != null && previous != null && previous.page != page
        val readsLikePrevious = reel.fingerprint != null && reel.fingerprint == previous?.fingerprint
        val knownAsThatReel = page != null && pageFingerprints[page] == reel.fingerprint
        if (movedPage && readsLikePrevious && !knownAsThatReel) {
            reel.fingerprintUsable = false
            reel.fingerprint = null
        }
        current = reel
        return reel
    }

    private fun remember(
        page: Int,
        fingerprint: String?,
    ) {
        pageFingerprints.remove(page)
        pageFingerprints[page] = fingerprint
        while (pageFingerprints.size > PAGE_MEMORY) pageFingerprints.remove(pageFingerprints.keys.first())
    }

    private fun creatorsDiffer(
        open: String?,
        seen: String?,
    ): Boolean = open != null && seen != null && !open.equals(seen, ignoreCase = true)

    private class Reading(
        val app: SourceApp,
        val atMs: Long,
        val creator: String?,
        val caption: String?,
        val fingerprint: String?,
        val page: Int?,
    )

    private inner class Reel(
        val id: String,
        val app: SourceApp,
        val startedAtMs: Long,
        var page: Int?,
        var creator: String?,
        var caption: String?,
        var fingerprint: String?,
    ) {
        /** False when this reel cannot be told apart from the one before it by its content. */
        var fingerprintUsable = true

        /** A later reading of this reel: fill what was missing, and apply the caption lock. */
        fun absorb(reading: Reading) {
            if (page == null) page = reading.page
            val locked = reading.atMs - startedAtMs >= captionLockMs
            val seen = reading.caption
            when {
                seen == null -> Unit
                !locked -> {
                    caption = seen
                    fingerprint = reading.fingerprint.takeIf { fingerprintUsable }
                }
                extends(seen, caption) -> caption = seen
            }
            if (creator == null && reading.creator != null) {
                creator = reading.creator
                // The fingerprint names the creator too: take the reading's when it keys this caption.
                if (fingerprintUsable && ReelKey.captionCore(seen) == ReelKey.captionCore(caption)) {
                    fingerprint = reading.fingerprint
                }
            }
        }

        /** [seen] is [open] with more of it revealed. */
        private fun extends(
            seen: String,
            open: String?,
        ): Boolean {
            val shown = ReelKey.captionCore(open) ?: return false
            val longer = ReelKey.captionCore(seen) ?: return false
            return longer.length > shown.length && longer.startsWith(shown)
        }
    }

    companion object {
        /** How long after a reel first appears its caption may still be set or replaced. */
        const val CAPTION_LOCK_MS = 2_000L

        /** How many recently settled pages keep their fingerprint for a swipe back. */
        private const val PAGE_MEMORY = 16
    }
}
