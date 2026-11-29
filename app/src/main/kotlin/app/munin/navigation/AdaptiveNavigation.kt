package app.munin.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.munin.R
import app.munin.core.ui.theme.MuninShape
import app.munin.core.ui.theme.MuninTheme
import app.munin.core.ui.window.LocalWindowSize
import app.munin.core.ui.window.NavigationStyle
import app.munin.core.ui.window.navigationStyleFor
import kotlinx.coroutines.launch

/**
 * Presents the top-level destinations in whatever container suits the current window.
 *
 * One decision — [navigationStyleFor] — chooses between three containers, so the rule lives in a
 * tested pure function and this file only draws the result:
 *  - [NavigationStyle.BOTTOM_BAR] on an ordinary phone
 *  - [NavigationStyle.RAIL] on an unfolded Galaxy Z Fold, and on anything short (a phone in landscape)
 *  - [NavigationStyle.PERMANENT_DRAWER] on a tablet with width to spare
 *
 * Every destination stays reachable in all three. Nothing is dropped at a small size — the narrow
 * layout moves the less-frequent half behind a menu button rather than shrinking eight items until
 * none of them can be tapped.
 */
@Composable
internal fun AdaptiveNavigationScaffold(
    currentRoute: String?,
    onNavigate: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    when (navigationStyleFor(LocalWindowSize.current)) {
        NavigationStyle.BOTTOM_BAR -> BottomBarLayout(currentRoute, onNavigate, content)
        NavigationStyle.RAIL -> RailLayout(currentRoute, onNavigate, content)
        NavigationStyle.PERMANENT_DRAWER -> PermanentDrawerLayout(currentRoute, onNavigate, content)
    }
}

/**
 * Phone layout: four destinations in the bar, the rest a tap away in a modal menu.
 *
 * The menu lists all eight, and highlights the current one, so it is a map of the app rather than a
 * bin for what did not fit.
 */
@Composable
private fun BottomBarLayout(
    currentRoute: String?,
    onNavigate: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val line = MuninTheme.colors.line
    val inMenu =
        DESTINATIONS.any { it.route == currentRoute } &&
            PRIMARY_DESTINATIONS.none { it.route == currentRoute }

    ModalNavigationDrawer(
        drawerState = drawerState,
        // Only grab horizontal drags while the menu is already open: an edge-swipe gesture that is
        // always armed competes with content that scrolls sideways.
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.testTag(NAV_MENU_TAG)) {
                DestinationList(currentRoute) { route ->
                    scope.launch { drawerState.close() }
                    onNavigate(route)
                }
            }
        },
    ) {
        Scaffold(
            bottomBar = {
                // The page's own canvas under a hairline, rather than a tinted, raised bar.
                NavigationBar(
                    modifier =
                        Modifier
                            .drawBehind {
                                drawLine(line, Offset.Zero, Offset(size.width, 0f), strokeWidth = 1.dp.toPx())
                            }.testTag(NAV_BAR_TAG),
                    containerColor = MuninTheme.colors.canvas,
                    tonalElevation = 0.dp,
                ) {
                    PRIMARY_DESTINATIONS.forEach { dest ->
                        val label = stringResource(dest.label)
                        NavigationBarItem(
                            selected = currentRoute == dest.route,
                            onClick = { onNavigate(dest.route) },
                            icon = { Icon(dest.icon, contentDescription = null) },
                            label = { BarLabel(label) },
                            modifier = Modifier.testTag(navItemTag(dest.route)),
                        )
                    }
                    NavigationBarItem(
                        // Selected when the user is on a destination this menu holds, so the bar never
                        // claims they are somewhere they are not.
                        selected = inMenu,
                        onClick = { scope.launch { drawerState.open() } },
                        icon = { Icon(Icons.Filled.Menu, contentDescription = null) },
                        label = { BarLabel(stringResource(R.string.nav_more)) },
                        modifier = Modifier.testTag(NAV_MORE_TAG),
                    )
                }
            },
        ) { padding ->
            ContentPane(Modifier.padding(padding), content)
        }
    }
}

/** Unfolded-foldable and short-window layout: all eight destinations down the leading edge. */
@Composable
private fun RailLayout(
    currentRoute: String?,
    onNavigate: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    Row(modifier = Modifier.fillMaxSize()) {
        // The rail scrolls because it genuinely has to: eight labelled rail items are taller than a
        // phone held in landscape (~412dp) is tall, and that is one of the windows that gets a rail.
        NavigationRail(
            modifier = Modifier.verticalScroll(rememberScrollState()).testTag(NAV_RAIL_TAG),
        ) {
            DESTINATIONS.forEach { dest ->
                val label = stringResource(dest.label)
                NavigationRailItem(
                    selected = currentRoute == dest.route,
                    onClick = { onNavigate(dest.route) },
                    icon = { Icon(dest.icon, contentDescription = null) },
                    label = { Text(label) },
                    modifier = Modifier.testTag(navItemTag(dest.route)),
                )
            }
        }
        ContentPane(Modifier, content)
    }
}

/** Tablet layout: every destination visible and labelled, no menu to open. */
@Composable
private fun PermanentDrawerLayout(
    currentRoute: String?,
    onNavigate: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    PermanentNavigationDrawer(
        drawerContent = {
            PermanentDrawerSheet(modifier = Modifier.testTag(NAV_DRAWER_TAG)) {
                DestinationList(currentRoute, onNavigate)
            }
        },
    ) {
        ContentPane(Modifier, content)
    }
}

/** The full destination list, shared by the modal menu and the permanent drawer. */
@Composable
private fun DestinationList(
    currentRoute: String?,
    onNavigate: (String) -> Unit,
) {
    // Scrolls for the same reason the rail does: eight labelled rows plus the heading exceed the
    // shortest window that is ever given a drawer.
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.nav_menu_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 28.dp, vertical = 20.dp),
        )
        DESTINATIONS.forEach { dest ->
            val label = stringResource(dest.label)
            NavigationDrawerItem(
                label = { Text(label) },
                icon = { Icon(dest.icon, contentDescription = null) },
                selected = currentRoute == dest.route,
                onClick = { onNavigate(dest.route) },
                shape = MuninShape.control,
                modifier =
                    Modifier
                        .padding(NavigationDrawerItemDefaults.ItemPadding)
                        .testTag(menuItemTag(dest.route)),
            )
        }
    }
}

/**
 * The screen content, held to a readable width.
 *
 * On a 1280dp tablet an unconstrained single column of text runs to well over 200 characters a line,
 * which is slower to read than the phone layout it replaced. Capping and centring costs nothing on a
 * phone — the window is already narrower than the cap — so this applies at every size rather than
 * being another branch to get wrong.
 */
@Composable
private fun ContentPane(
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(modifier = Modifier.fillMaxWidth().widthIn(max = MAX_CONTENT_WIDTH)) { content() }
    }
}

private val MAX_CONTENT_WIDTH = 840.dp

// Test handles. Navigation is the one surface where a layout regression is invisible in a unit test
// and obvious to a user, so the size-class tests assert on these directly.
internal const val NAV_BAR_TAG = "nav_bar"
internal const val NAV_RAIL_TAG = "nav_rail"
internal const val NAV_DRAWER_TAG = "nav_drawer"
internal const val NAV_MENU_TAG = "nav_menu"
internal const val NAV_MORE_TAG = "nav_more"

/** A destination shown directly in the bar or rail. */
internal fun navItemTag(route: String) = "nav_item_$route"

/**
 * The same destination shown inside the menu or drawer. Deliberately a DIFFERENT tag: on a phone the
 * bar and the (closed) menu are composed at the same time, so a shared tag would match two nodes.
 */
internal fun menuItemTag(route: String) = "nav_menu_item_$route"

/**
 * A bottom-bar label on one line. Five items share a phone's width, and at common display sizes
 * "Knowledge" wrapped onto two lines and pushed its icon up. The label steps its size down until it
 * fits, and draws only once it does.
 */
@Composable
private fun BarLabel(text: String) {
    val base = MaterialTheme.typography.labelSmall
    var style by remember(text, base) { mutableStateOf(base) }
    var fits by remember(text, base) { mutableStateOf(false) }
    Text(
        text = text,
        style = style,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.drawWithContent { if (fits) drawContent() },
        onTextLayout = { layout ->
            if (layout.didOverflowWidth && style.fontSize.value > MIN_BAR_LABEL_SP) {
                style = style.copy(fontSize = style.fontSize * BAR_LABEL_STEP, letterSpacing = 0.sp)
            } else {
                fits = true
            }
        },
    )
}

private const val MIN_BAR_LABEL_SP = 9f
private const val BAR_LABEL_STEP = 0.92f
