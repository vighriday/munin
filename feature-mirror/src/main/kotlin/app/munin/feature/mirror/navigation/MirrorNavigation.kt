package app.munin.feature.mirror.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.munin.feature.mirror.MirrorScreen

const val MIRROR_ROUTE = "mirror"

/**
 * Registers the Mirror destination. [onOpenWeekly] opens What Changed and [onOpenTopic] a topic's page;
 * the app owns those routes, so the Mirror only asks for them.
 */
fun NavGraphBuilder.mirrorScreen(
    onOpenWeekly: () -> Unit,
    onOpenTopic: (String) -> Unit,
) {
    composable(MIRROR_ROUTE) { MirrorScreen(onOpenWeekly = onOpenWeekly, onOpenTopic = onOpenTopic) }
}
