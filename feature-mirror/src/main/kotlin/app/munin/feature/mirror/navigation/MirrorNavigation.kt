package app.munin.feature.mirror.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import app.munin.feature.mirror.MirrorScreen

const val MIRROR_ROUTE = "mirror"

/** Registers the Mirror destination. Top-level nav is the app's bottom bar, so it takes no callback. */
fun NavGraphBuilder.mirrorScreen() {
    composable(MIRROR_ROUTE) { MirrorScreen() }
}
