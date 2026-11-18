package app.munin.navigation

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.munin.core.ui.window.LocalWindowSize
import app.munin.core.ui.window.MuninWindowSize
import app.munin.core.ui.window.WindowSizeClass
import app.munin.core.ui.window.currentWindowSize
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Form-factor behaviour of the top-level navigation.
 *
 * Navigation is layout, and a layout regression on hardware nobody has on their desk is invisible in
 * an ordinary unit test — which is how eight items ended up in a bar built for five. These run on the
 * JVM under Robolectric at real device sizes, so a regression fails the build rather than waiting for
 * someone to unfold a phone.
 *
 * `application = Application::class` keeps Hilt out of it: this is a layout test, and standing up the
 * real `@HiltAndroidApp` graph would make it slower and able to fail for unrelated reasons.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class AdaptiveNavigationTest {
    @get:Rule val compose = createComposeRule()

    private var navigatedTo: String? = null

    /** Render the navigation at an explicit window size, bypassing the configuration. */
    private fun atSize(
        width: WindowSizeClass,
        height: WindowSizeClass = WindowSizeClass.MEDIUM,
        currentRoute: String = DESTINATIONS.first().route,
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalWindowSize provides MuninWindowSize(width, height)) {
                AdaptiveNavigationScaffold(
                    currentRoute = currentRoute,
                    onNavigate = { navigatedTo = it },
                    content = {},
                )
            }
        }
    }

    // --- Which container appears ---

    @Test
    fun `a phone gets a bottom bar`() {
        atSize(WindowSizeClass.COMPACT)
        compose.onNodeWithTag(NAV_BAR_TAG).assertIsDisplayed()
        compose.onNodeWithTag(NAV_RAIL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(NAV_DRAWER_TAG).assertDoesNotExist()
    }

    @Test
    fun `an unfolded Galaxy Z Fold gets a rail, not the phone layout`() {
        // The Fold's inner screen is ~690dp: MEDIUM, never EXPANDED. Treating "large" as EXPANDED
        // would leave the phone bar in place on the device this whole change exists for.
        atSize(WindowSizeClass.MEDIUM)
        compose.onNodeWithTag(NAV_RAIL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(NAV_BAR_TAG).assertDoesNotExist()
    }

    @Test
    fun `a tablet gets a permanent drawer`() {
        atSize(WindowSizeClass.EXPANDED)
        compose.onNodeWithTag(NAV_DRAWER_TAG).assertIsDisplayed()
        compose.onNodeWithTag(NAV_BAR_TAG).assertDoesNotExist()
    }

    @Test
    fun `a short window never spends its scarce height on a bottom bar`() {
        // A phone in landscape: wide, but only ~412dp tall.
        atSize(WindowSizeClass.EXPANDED, height = WindowSizeClass.COMPACT)
        compose.onNodeWithTag(NAV_RAIL_TAG).assertIsDisplayed()
        compose.onNodeWithTag(NAV_BAR_TAG).assertDoesNotExist()
    }

    // --- What the bar may hold ---

    @Test
    fun `the bottom bar stays within the five slots Material allows`() {
        // NavigationBar divides its width evenly, so this is not a matter of taste: eight items on a
        // Fold's 344dp cover screen are 43dp wide, under Android's 48dp minimum touch target.
        assertThat(PRIMARY_DESTINATIONS).hasSize(4)
        atSize(WindowSizeClass.COMPACT)
        PRIMARY_DESTINATIONS.forEach { dest ->
            compose.onNodeWithTag(navItemTag(dest.route)).assertIsDisplayed()
        }
        compose.onNodeWithTag(NAV_MORE_TAG).assertIsDisplayed()
        // The rest are not crammed in alongside them.
        (DESTINATIONS - PRIMARY_DESTINATIONS.toSet()).forEach { dest ->
            compose.onNodeWithTag(navItemTag(dest.route)).assertDoesNotExist()
        }
    }

    // --- The invariant that matters most: nothing becomes unreachable ---

    @Test
    fun `every destination is reachable on a phone, through the menu`() {
        atSize(WindowSizeClass.COMPACT)
        compose.onNodeWithTag(NAV_MORE_TAG).performClick()
        // The menu lists ALL of them, including the four already in the bar, so it reads as a map of
        // the app rather than a bin for whatever did not fit.
        DESTINATIONS.forEach { dest ->
            compose.onNodeWithTag(menuItemTag(dest.route)).assertExists()
        }
    }

    @Test
    fun `every destination is reachable on a foldable without opening anything`() {
        atSize(WindowSizeClass.MEDIUM)
        DESTINATIONS.forEach { dest ->
            compose.onNodeWithTag(navItemTag(dest.route)).assertExists()
        }
    }

    @Test
    fun `every destination is reachable on a tablet without opening anything`() {
        atSize(WindowSizeClass.EXPANDED)
        DESTINATIONS.forEach { dest ->
            compose.onNodeWithTag(menuItemTag(dest.route)).assertExists()
        }
    }

    // --- Tapping reports the right destination ---

    @Test
    fun `tapping a bar item navigates to that destination`() {
        atSize(WindowSizeClass.COMPACT)
        val target = PRIMARY_DESTINATIONS[2]
        // No scrolling here on purpose: every bar item must be on screen and tappable as it stands.
        // That is the whole reason the bar holds four and not eight.
        compose.onNodeWithTag(navItemTag(target.route)).performClick()
        assertThat(navigatedTo).isEqualTo(target.route)
    }

    @Test
    fun `tapping a rail item navigates to that destination`() {
        atSize(WindowSizeClass.MEDIUM)
        val target = DESTINATIONS.last()
        // The rail genuinely scrolls — eight labelled items are taller than a short window — so reach
        // the last one the way a user would rather than asserting only on what happens to be visible.
        compose.onNodeWithTag(navItemTag(target.route)).performScrollTo().performClick()
        assertThat(navigatedTo).isEqualTo(target.route)
    }

    /**
     * Activating a menu entry navigates — and does so through the accessibility path.
     *
     * Stated plainly, because it is a real limit of this test rather than a trick to make it pass:
     * injected TOUCH events do not reach a `ModalNavigationDrawer` sheet under Robolectric, even
     * though the sheet reports on-screen bounds and `assertIsDisplayed` passes. So this drives the
     * node's click ACTION instead, which is the same route TalkBack takes to activate a control — the
     * menu is proven operable by a screen reader, and the callback wiring is proven correct, but the
     * finger-on-glass path for the modal menu specifically is left to on-device checking. The bar and
     * rail tests above do inject real touches, so the tap path is not untested overall.
     */
    @Test
    fun `activating a menu item navigates to that destination`() {
        atSize(WindowSizeClass.COMPACT)
        compose.onNodeWithTag(NAV_MORE_TAG).performClick()
        compose.onNodeWithTag(NAV_MENU_TAG).assertIsDisplayed()
        // The last one, so this covers an entry that has to be scrolled to as well.
        val target = DESTINATIONS.last()
        compose.onNodeWithTag(menuItemTag(target.route)).assertHasClickAction()
        compose.onNodeWithTag(menuItemTag(target.route)).performSemanticsAction(SemanticsActions.OnClick)
        assertThat(navigatedTo).isEqualTo(target.route)
    }

    // --- The window size actually comes from the window ---

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "w690dp-h829dp")
    fun `an unfolded Fold is read from the configuration, not just from the pure function`() {
        // Proves the wiring, not only the arithmetic: without this, `currentWindowSize` could read the
        // wrong dimension and every other test here would still pass.
        var observed: MuninWindowSize? = null
        compose.setContent { observed = currentWindowSize() }
        assertThat(observed?.width).isEqualTo(WindowSizeClass.MEDIUM)
    }

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp")
    fun `an ordinary phone is read from the configuration`() {
        var observed: MuninWindowSize? = null
        compose.setContent { observed = currentWindowSize() }
        assertThat(observed?.width).isEqualTo(WindowSizeClass.COMPACT)
        assertThat(observed?.height).isEqualTo(WindowSizeClass.EXPANDED)
    }
}
