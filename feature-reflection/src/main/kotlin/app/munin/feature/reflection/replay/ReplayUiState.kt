package app.munin.feature.reflection.replay

/** One page of the replay — what Munin kept from a single reel. */
data class ReplayPage(
    val memoryId: String?,
    val creator: String?,
    val caption: String?,
    val takeaway: String?,
    val dwellMs: Long,
)

data class ReplayUiState(
    val loading: Boolean = true,
    val pages: List<ReplayPage> = emptyList(),
    /** The page to open on: the reel the person came from, or the first. */
    val startPage: Int = 0,
    /**
     * True when the session could not be read at all.
     *
     * A FIRST-CLASS state, for the same reason Recall has one and Weekly now does:
     * without it a failed read leaves `loading` true forever and the screen sits on "Loading the
     * session…" indefinitely, which reads as the session being gone rather than unreadable.
     */
    val failed: Boolean = false,
) {
    val isEmpty: Boolean get() = !loading && !failed && pages.isEmpty()
}
