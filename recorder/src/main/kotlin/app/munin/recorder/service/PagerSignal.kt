package app.munin.recorder.service

/**
 * Reads the page a reel pager settled on from a scroll event.
 *
 * Both players are vertical pagers that show one reel at a time. A scroll event reports the first and
 * last item it shows and how many it holds. When exactly one item shows, the swipe has settled and
 * that item's index is the reel on screen; mid-swipe two items show and there is no page to report.
 *
 * Other lists scroll too (a comment list, a caption). They are told apart by size: the pager fills
 * most of the screen, a list in a sheet does not. Anything else reports no page, and identity falls
 * back to what the screen shows.
 */
internal object PagerSignal {
    /** The settled page, or null when this scroll did not come from a pager resting on one page. */
    fun settledPage(
        fromIndex: Int,
        toIndex: Int,
        itemCount: Int,
        sourceHeightPx: Int,
        screenHeightPx: Int,
    ): Int? {
        val restingOnOnePage = fromIndex == toIndex
        val inRange = fromIndex in 0 until itemCount
        if (!restingOnOnePage || itemCount < 2 || !inRange) return null
        if (screenHeightPx <= 0 || sourceHeightPx * PERCENT < screenHeightPx * MIN_SCREEN_SHARE_PERCENT) return null
        return fromIndex
    }

    private const val PERCENT = 100

    /** A pager covers at least this share of the screen's height; a sheet's list does not. */
    private const val MIN_SCREEN_SHARE_PERCENT = 70
}
