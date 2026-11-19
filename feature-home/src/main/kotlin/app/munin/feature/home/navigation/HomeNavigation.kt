package app.munin.feature.home.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.munin.feature.home.HomeScreen

const val HOME_ROUTE = "home"

/**
 * Registers the Home destination. [header] is a slot the app fills with the capture control bar
 * (kept out of `:feature-home` to avoid depending on the Recorder's Android services). Top-level
 * navigation is handled by the bottom bar in the app's nav host, so Home takes no navigation callback.
 */
fun NavGraphBuilder.homeScreen(
    onOpenSettings: () -> Unit,
    header: @Composable () -> Unit = {},
) {
    composable(HOME_ROUTE) { HomeScreen(onOpenSettings = onOpenSettings, header = header) }
}
