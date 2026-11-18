package app.munin.feature.settings.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.munin.feature.settings.SettingsScreen

const val SETTINGS_ROUTE = "settings"

/**
 * Registers the Settings / Privacy Center destination. [appLockSupported] is supplied by `:app`, which
 * owns the biometric APIs needed to know whether this device can satisfy an unlock prompt at all.
 */
fun NavGraphBuilder.settingsScreen(appLockSupported: Boolean) {
    composable(SETTINGS_ROUTE) { SettingsScreen(appLockSupported = appLockSupported) }
}
