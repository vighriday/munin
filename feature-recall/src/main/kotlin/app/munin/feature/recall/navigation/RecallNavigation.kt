package app.munin.feature.recall.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.munin.feature.recall.RecallScreen

const val RECALL_ROUTE = "recall"

/** Registers Recall and forwards a selected result to the app's card destination. */
fun NavGraphBuilder.recallScreen(onOpenCard: (String) -> Unit) {
    composable(RECALL_ROUTE) { RecallScreen(onOpenCard = onOpenCard) }
}
