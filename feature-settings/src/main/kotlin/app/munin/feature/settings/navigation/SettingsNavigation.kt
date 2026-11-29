package app.munin.feature.settings.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.munin.feature.settings.SettingsScreen
import app.munin.feature.settings.flights.FlightsScreen

const val SETTINGS_ROUTE = "settings"
const val FLIGHTS_ROUTE = "flights"

/**
 * Registers the Settings / Privacy Center destination. [appLockSupported] is supplied by `:app`, which
 * owns the biometric APIs needed to know whether this device can satisfy an unlock prompt at all.
 * [onOpenFlights] opens [FLIGHTS_ROUTE] from the privacy section.
 */
fun NavGraphBuilder.settingsScreen(
    appLockSupported: Boolean,
    onOpenFlights: () -> Unit,
) {
    composable(SETTINGS_ROUTE) { SettingsScreen(appLockSupported = appLockSupported, onOpenFlights = onOpenFlights) }
}

/** Registers Flights: every request that left the phone, read from the AI ledger. */
fun NavGraphBuilder.flightsScreen() {
    composable(FLIGHTS_ROUTE) { FlightsScreen() }
}
