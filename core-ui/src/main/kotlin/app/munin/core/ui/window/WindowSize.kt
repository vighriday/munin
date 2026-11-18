package app.munin.core.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration

/**
 * Form-factor support. Before this the app had no notion of window size at all: every
 * device — a 344dp foldable cover screen, a 690dp unfolded Galaxy Z Fold, an 800dp tablet — got the
 * identical phone layout with an eight-item bottom bar.
 *
 * The measurements come from [LocalConfiguration], which reports the size of the app's WINDOW rather
 * than the physical display. That distinction is the whole point on the devices this targets: a
 * split-screen or free-form window on a tablet is genuinely compact, and an app occupying half an
 * unfolded Fold must lay itself out for the half it actually has. Configuration changes recompose
 * this automatically, so folding, unfolding, rotating, and resizing a multi-window app all re-derive
 * the layout with no listener to leak.
 *
 * Deliberately dependency-free: the breakpoints are a pure function of two integers, so they are unit
 * tested against real device dimensions instead of being asserted only through a UI harness.
 */
enum class WindowSizeClass {
    COMPACT,
    MEDIUM,
    EXPANDED,
}

/** The window's width and height buckets. Both matter — see [navigationStyleFor]. */
data class MuninWindowSize(
    val width: WindowSizeClass,
    val height: WindowSizeClass,
)

/**
 * The canonical Material 3 / Android breakpoints, in density-independent pixels.
 *
 * Width, and where real hardware lands (portrait unless noted):
 *  - `< 600`  COMPACT  — Pixel 8 (412dp), Galaxy Z Flip unfolded (411dp), **Z Fold cover screen (344dp)**
 *  - `< 840`  MEDIUM   — **Galaxy Z Fold inner screen (~690dp)**, Galaxy Tab S9 portrait (800dp)
 *  - `>=840`  EXPANDED — tablets in landscape (1280dp), desktop-class windows
 *
 * The unfolded Fold landing in MEDIUM rather than EXPANDED is the single most consequential fact
 * here: Samsung's flagship foldable never reaches the expanded bucket in portrait, so treating
 * "large screen" as a synonym for EXPANDED would leave the phone layout in place on exactly the
 * device that most needs a different one.
 */
private const val WIDTH_MEDIUM_DP = 600
private const val WIDTH_EXPANDED_DP = 840

/**
 * Height breakpoints. `< 480` is the case that matters: a phone in landscape, and a foldable's cover
 * screen, have plenty of width and almost no vertical room.
 */
private const val HEIGHT_MEDIUM_DP = 480
private const val HEIGHT_EXPANDED_DP = 900

/** Pure breakpoint mapping. Separate from Compose so it can be tested against real device sizes. */
fun windowSizeFor(
    widthDp: Int,
    heightDp: Int,
): MuninWindowSize =
    MuninWindowSize(
        width =
            when {
                widthDp < WIDTH_MEDIUM_DP -> WindowSizeClass.COMPACT
                widthDp < WIDTH_EXPANDED_DP -> WindowSizeClass.MEDIUM
                else -> WindowSizeClass.EXPANDED
            },
        height =
            when {
                heightDp < HEIGHT_MEDIUM_DP -> WindowSizeClass.COMPACT
                heightDp < HEIGHT_EXPANDED_DP -> WindowSizeClass.MEDIUM
                else -> WindowSizeClass.EXPANDED
            },
    )

/** How the top-level destinations should be presented at a given window size. */
enum class NavigationStyle {
    /** Bar across the bottom. Only for a window that is narrow AND has vertical room to spare. */
    BOTTOM_BAR,

    /** Vertical rail down the leading edge. The right answer for an unfolded Fold. */
    RAIL,

    /** Always-visible labelled drawer. Only where there is width to give away. */
    PERMANENT_DRAWER,
}

/**
 * Chooses the navigation container. Encoded as a pure function so the rule is testable and stated
 * once, rather than as size checks scattered through the UI.
 *
 * The height rule comes first and is the non-obvious one: a phone held in landscape has EXPANDED
 * width but only ~412dp of height, and a bottom bar plus its labels would spend perhaps a sixth of
 * the remaining vertical space on navigation. When height is the scarce dimension, navigation moves
 * to the side regardless of how wide the window is.
 */
fun navigationStyleFor(size: MuninWindowSize): NavigationStyle =
    when {
        size.height == WindowSizeClass.COMPACT -> NavigationStyle.RAIL
        size.width == WindowSizeClass.COMPACT -> NavigationStyle.BOTTOM_BAR
        size.width == WindowSizeClass.MEDIUM -> NavigationStyle.RAIL
        else -> NavigationStyle.PERMANENT_DRAWER
    }

/**
 * The window size for the current composition.
 *
 * Defaults to a compact phone: if a preview or a test forgets to provide one, the failure mode is the
 * layout that was already shipping, not a crash or a tablet layout on a phone.
 */
val LocalWindowSize =
    staticCompositionLocalOf {
        MuninWindowSize(WindowSizeClass.COMPACT, WindowSizeClass.MEDIUM)
    }

/** Reads the current window size straight from the configuration. Recomposes when the window resizes. */
@Composable
@ReadOnlyComposable
fun currentWindowSize(): MuninWindowSize {
    val configuration = LocalConfiguration.current
    return windowSizeFor(configuration.screenWidthDp, configuration.screenHeightDp)
}
