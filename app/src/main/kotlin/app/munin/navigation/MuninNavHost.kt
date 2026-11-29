package app.munin.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.munin.diagnostic.DiagnosticBar
import app.munin.feature.home.navigation.HOME_ROUTE
import app.munin.feature.home.navigation.homeScreen
import app.munin.feature.knowledge.navigation.cardScreen
import app.munin.feature.knowledge.navigation.creatorScreen
import app.munin.feature.knowledge.navigation.knowledgeScreen
import app.munin.feature.knowledge.navigation.revisitScreen
import app.munin.feature.knowledge.navigation.topicScreen
import app.munin.feature.mirror.navigation.mirrorScreen
import app.munin.feature.observability.navigation.consumedScreen
import app.munin.feature.observability.navigation.observabilityScreen
import app.munin.feature.recall.navigation.recallScreen
import app.munin.feature.reflection.navigation.WEEKLY_ROUTE
import app.munin.feature.reflection.navigation.challengeScreen
import app.munin.feature.reflection.navigation.replayRoute
import app.munin.feature.reflection.navigation.replayScreen
import app.munin.feature.reflection.navigation.weeklyScreen
import app.munin.feature.settings.navigation.FLIGHTS_ROUTE
import app.munin.feature.settings.navigation.SETTINGS_ROUTE
import app.munin.feature.settings.navigation.flightsScreen
import app.munin.feature.settings.navigation.settingsScreen
import app.munin.security.isAppLockSupported
import app.munin.selfcheck.SelfCheckBar
import app.munin.setup.SetupConsole

/**
 * The root navigation host. The top-level destinations are peers — no forward-only chains, no
 * dead-end screens — and each feature contributes its own destination via a `NavGraphBuilder`
 * extension, so the app wires them without depending on their internals.
 *
 * How those peers are PRESENTED is a form-factor decision and lives in [AdaptiveNavigationScaffold]
 * a bar on a phone, a rail on an unfolded foldable, a permanent drawer on a tablet.
 */
@Composable
fun MuninNavHost(navController: NavHostController = rememberNavController()) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    // Whether this device can satisfy an unlock prompt at all — `:app` owns the biometric APIs, so the
    // capability is resolved here and handed to the (framework-free) settings feature.
    val context = LocalContext.current
    val appLockSupported = remember(context) { isAppLockSupported(context) }

    AdaptiveNavigationScaffold(
        currentRoute = currentRoute,
        onNavigate = { route -> navController.navigateToTab(route, currentRoute) },
    ) {
        NavHost(navController = navController, startDestination = HOME_ROUTE) {
            homeScreen(
                onOpenSettings = { navController.navigateToTab(SETTINGS_ROUTE, currentRoute) },
                onOpenCard = { navController.navigate("card/$it") },
                header = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // ONE control surface. It replaced the capture bar and the personal-context
                        // bar that used to stack here: turning Munin fully on had meant visiting
                        // four controls across three screens, and the personal-context card was a
                        // second, unlocalized copy of a switch that already lives in Settings.
                        SetupConsole()
                        DiagnosticBar() // debug-only; renders nothing in release
                        SelfCheckBar() // debug-only: real SQLCipher/Keystore self-checks on-device
                    }
                },
            )
            observabilityScreen()
            consumedScreen(onReplaySession = { navController.navigate(replayRoute(it)) })
            // Selecting a typed Recall result explicitly requests its detail card, so this
            // user-initiated path shares Recall's exception for sensitive memory text.
            recallScreen(onOpenCard = { navController.navigate("card/$it") })
            mirrorScreen(
                onOpenWeekly = { navController.navigate(WEEKLY_ROUTE) },
                onOpenTopic = { navController.navigate("topic/$it") },
            )
            // Knowledge surfaces: the index tab + drill-down pages.
            knowledgeScreen(
                onOpenCreator = { navController.navigate("creator/$it") },
                onOpenTopic = { navController.navigate("topic/$it") },
                // T1 suggestion routes
                onOpenRoute = { navController.navigate(it) },
            )
            creatorScreen(onOpenCard = { navController.navigate("card/$it") })
            topicScreen(onOpenCard = { navController.navigate("card/$it") })
            // The card's source is the feed it was watched in: replay that session, opening on this reel.
            cardScreen(onOpenSource = { navController.navigate(replayRoute(it.sessionId, it.memoryId)) })
            // Automation (T2): the auto-built Revisit queue.
            revisitScreen(onOpenCard = { navController.navigate("card/$it") })
            // Reflection surfaces: the Recall Challenge tab + Weekly + Replay drill-down.
            challengeScreen(onOpenSource = { navController.navigate("card/$it") })
            weeklyScreen()
            replayScreen(onOpenSource = { navController.navigate("card/$it") })
            // Settings / Privacy Center — the only surface that can arm the app lock.
            settingsScreen(
                appLockSupported = appLockSupported,
                onOpenFlights = { navController.navigate(FLIGHTS_ROUTE) },
            )
            // Flights: every request that left the phone, reached from Settings' privacy section.
            flightsScreen()
        }
    }
}

/** Switch tabs without stacking duplicates; preserve each tab's scroll/expansion state. */
private fun NavHostController.navigateToTab(
    route: String,
    currentRoute: String?,
) {
    if (route == currentRoute) return
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
