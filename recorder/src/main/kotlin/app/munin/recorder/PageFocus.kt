package app.munin.recorder

/**
 * Keeps the reel that fills the screen when a held swipe shows parts of two.
 *
 * Mid-swipe the tree holds both pages, and reading "the first creator" and "the longest caption" from
 * all of it could credit one reel's creator with the other's caption. Each page has a node that spans
 * it (a page node); the one with the most of its height on screen is the reel being watched, and a
 * node whose middle lies inside another page's span belongs to that other reel.
 *
 * Nodes with no recorded position are kept, so screens and fixtures without positions read as before.
 */
object PageFocus {
    fun focusedPage(
        fields: List<NodeField>,
        isPageNode: (NodeField) -> Boolean,
    ): List<NodeField> {
        val pages = fields.filter { it.bounds != null && isPageNode(it) }
        if (pages.size < 2) return fields
        val focus = pages.maxBy { it.bounds!!.height }.bounds!!
        val others = pages.mapNotNull { it.bounds }.filter { it != focus }
        return fields.filter { field ->
            val middle = field.bounds?.centerY ?: return@filter true
            middle in focus.top until focus.bottom || others.none { middle in it.top until it.bottom }
        }
    }
}
