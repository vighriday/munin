package app.munin.feature.observability.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.munin.feature.observability.ConsumedScreen
import app.munin.feature.observability.ObservabilityScreen

const val OBSERVABILITY_ROUTE = "observability"
const val CONSUMED_ROUTE = "consumed"

/** Registers the God View destination. Consumed is a sibling tab in the bottom bar, not a sub-page. */
fun NavGraphBuilder.observabilityScreen() {
    composable(OBSERVABILITY_ROUTE) { ObservabilityScreen() }
}

/** Registers the "Consumed" (app → session → reels) destination. [onReplaySession] replays a session. */
fun NavGraphBuilder.consumedScreen(onReplaySession: (String) -> Unit) {
    composable(CONSUMED_ROUTE) { ConsumedScreen(onReplaySession = onReplaySession) }
}
