package app.munin.recorder.service

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PagerSignalTest {
    private val screen = 2_400

    @Test
    fun `a full-screen pager resting on one page reports that page`() {
        assertThat(PagerSignal.settledPage(7, 7, 40, sourceHeightPx = 2_280, screenHeightPx = screen)).isEqualTo(7)
    }

    @Test
    fun `mid-swipe, with two pages showing, there is no page`() {
        assertThat(PagerSignal.settledPage(7, 8, 40, sourceHeightPx = 2_280, screenHeightPx = screen)).isNull()
    }

    @Test
    fun `a list in a sheet is not the pager even when one item shows`() {
        assertThat(PagerSignal.settledPage(3, 3, 120, sourceHeightPx = 1_100, screenHeightPx = screen)).isNull()
    }

    @Test
    fun `a scroll with no item range is not a page`() {
        assertThat(PagerSignal.settledPage(-1, -1, -1, sourceHeightPx = 2_280, screenHeightPx = screen)).isNull()
        assertThat(PagerSignal.settledPage(0, 0, 1, sourceHeightPx = 2_280, screenHeightPx = screen)).isNull()
    }
}
