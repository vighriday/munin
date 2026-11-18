package app.munin.core.ui.window

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Pins the form-factor breakpoints against REAL device dimensions rather than against
 * the constants themselves — a test that restates `600` proves only that the compiler works.
 *
 * Every dp figure below is derived from the device's actual resolution and density, so if someone
 * later "rounds" a breakpoint these tests report which phone in someone's pocket just changed layout.
 */
class WindowSizeTest {
    // --- Width: where real hardware lands ---

    @Test
    fun `a Pixel-class phone is compact`() {
        // Pixel 8: 1080x2400 @ 2.625 density.
        assertThat(windowSizeFor(412, 915).width).isEqualTo(WindowSizeClass.COMPACT)
    }

    @Test
    fun `an unfolded Galaxy Z Flip is still an ordinary phone`() {
        // Flip 5 main display: 1080x2640 @ 2.625. Folding a Flip changes its HEIGHT, not its class.
        assertThat(windowSizeFor(411, 1005).width).isEqualTo(WindowSizeClass.COMPACT)
    }

    @Test
    fun `a Galaxy Z Fold cover screen is compact, and narrower than any normal phone`() {
        // Fold 5 cover: 904x2316 @ 2.625 -> 344dp. Narrower than the 360dp most layouts assume.
        val cover = windowSizeFor(344, 882)
        assertThat(cover.width).isEqualTo(WindowSizeClass.COMPACT)
    }

    @Test
    fun `an unfolded Galaxy Z Fold is MEDIUM, not expanded`() {
        // Fold 5 inner: 1812x2176 @ 2.625 -> ~690x829dp. This is the finding that drives the whole
        // design: Samsung's flagship foldable NEVER reaches EXPANDED in portrait, so any code that
        // treats "big screen" as EXPANDED leaves the phone layout on the device that most needs a
        // different one.
        assertThat(windowSizeFor(690, 829).width).isEqualTo(WindowSizeClass.MEDIUM)
    }

    @Test
    fun `a tablet in portrait is medium and in landscape is expanded`() {
        // Galaxy Tab S9: 1600x2560 @ 2.0 -> 800x1280dp portrait.
        assertThat(windowSizeFor(800, 1280).width).isEqualTo(WindowSizeClass.MEDIUM)
        assertThat(windowSizeFor(1280, 800).width).isEqualTo(WindowSizeClass.EXPANDED)
    }

    @Test
    fun `the width boundaries are inclusive-below`() {
        assertThat(windowSizeFor(599, 800).width).isEqualTo(WindowSizeClass.COMPACT)
        assertThat(windowSizeFor(600, 800).width).isEqualTo(WindowSizeClass.MEDIUM)
        assertThat(windowSizeFor(839, 800).width).isEqualTo(WindowSizeClass.MEDIUM)
        assertThat(windowSizeFor(840, 800).width).isEqualTo(WindowSizeClass.EXPANDED)
    }

    // --- Height: the dimension a width-only implementation forgets ---

    @Test
    fun `a phone in landscape has almost no vertical room`() {
        assertThat(windowSizeFor(915, 412).height).isEqualTo(WindowSizeClass.COMPACT)
    }

    @Test
    fun `the height boundaries are inclusive-below`() {
        assertThat(windowSizeFor(400, 479).height).isEqualTo(WindowSizeClass.COMPACT)
        assertThat(windowSizeFor(400, 480).height).isEqualTo(WindowSizeClass.MEDIUM)
        assertThat(windowSizeFor(400, 899).height).isEqualTo(WindowSizeClass.MEDIUM)
        assertThat(windowSizeFor(400, 900).height).isEqualTo(WindowSizeClass.EXPANDED)
    }

    // --- The navigation rule ---

    @Test
    fun `an ordinary phone keeps its bottom bar`() {
        assertThat(navigationStyleFor(windowSizeFor(412, 915))).isEqualTo(NavigationStyle.BOTTOM_BAR)
    }

    @Test
    fun `an unfolded Fold gets a rail`() {
        assertThat(navigationStyleFor(windowSizeFor(690, 829))).isEqualTo(NavigationStyle.RAIL)
    }

    @Test
    fun `a landscape tablet gets a permanent drawer`() {
        assertThat(navigationStyleFor(windowSizeFor(1280, 800))).isEqualTo(NavigationStyle.PERMANENT_DRAWER)
    }

    @Test
    fun `a short window never spends its scarce height on a bottom bar`() {
        // A phone in landscape is EXPANDED-width but only ~412dp tall. Width alone would hand it a
        // permanent drawer AND leave a bottom bar eating the little height it has.
        assertThat(navigationStyleFor(windowSizeFor(915, 412))).isEqualTo(NavigationStyle.RAIL)
        // Same rule, taken to the extreme: a tablet in a short split-screen window.
        assertThat(navigationStyleFor(windowSizeFor(1280, 400))).isEqualTo(NavigationStyle.RAIL)
    }

    @Test
    fun `a compact phone in a short window is not given a bottom bar either`() {
        assertThat(navigationStyleFor(windowSizeFor(412, 400))).isEqualTo(NavigationStyle.RAIL)
    }
}
