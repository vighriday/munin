package app.munin.recorder

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PageFocusTest {
    private fun page(
        name: String,
        top: Int,
        bottom: Int,
    ) = NodeField(viewId = "page", contentDesc = name, bounds = NodeBounds(0, top, 1_080, bottom))

    private fun node(
        name: String,
        top: Int,
    ) = NodeField(viewId = null, text = name, bounds = NodeBounds(0, top, 1_080, top + 60))

    private val isPage: (NodeField) -> Boolean = { it.viewId == "page" }

    @Test
    fun `the page with most of the screen keeps its nodes and the other page's are dropped`() {
        val fields =
            listOf(page("old", 0, 700), node("old caption", 500), page("new", 700, 2_400), node("new caption", 2_200))

        val kept = PageFocus.focusedPage(fields, isPage).map { it.value }

        assertThat(kept).containsExactly("new", "new caption")
    }

    @Test
    fun `one page, or no positions, keeps everything`() {
        val single = listOf(page("only", 0, 2_400), node("caption", 2_200))
        val unpositioned = listOf(NodeField(viewId = "page", text = "a"), NodeField(viewId = "page", text = "b"))

        assertThat(PageFocus.focusedPage(single, isPage)).isEqualTo(single)
        assertThat(PageFocus.focusedPage(unpositioned, isPage)).isEqualTo(unpositioned)
    }

    @Test
    fun `chrome outside both pages is kept`() {
        val fields = listOf(page("old", 100, 700), page("new", 700, 2_300), node("nav bar", 2_320))

        assertThat(PageFocus.focusedPage(fields, isPage).map { it.value }).contains("nav bar")
    }
}
