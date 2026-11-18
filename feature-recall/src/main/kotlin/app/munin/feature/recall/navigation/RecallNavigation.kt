package app.munin.feature.recall.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.munin.feature.recall.RecallScreen

const val RECALL_ROUTE = "recall"

/** Registers the Recall destination. Top-level nav is the app's bottom bar, so it takes no callback. */
fun NavGraphBuilder.recallScreen() {
    composable(RECALL_ROUTE) { RecallScreen() }
}
