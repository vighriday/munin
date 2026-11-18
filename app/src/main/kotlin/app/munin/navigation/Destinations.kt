package app.munin.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.graphics.vector.ImageVector
import app.munin.R
import app.munin.feature.home.navigation.HOME_ROUTE
import app.munin.feature.knowledge.navigation.KNOWLEDGE_ROUTE
import app.munin.feature.mirror.navigation.MIRROR_ROUTE
import app.munin.feature.observability.navigation.CONSUMED_ROUTE
import app.munin.feature.observability.navigation.OBSERVABILITY_ROUTE
import app.munin.feature.recall.navigation.RECALL_ROUTE
import app.munin.feature.reflection.navigation.CHALLENGE_ROUTE
import app.munin.feature.settings.navigation.SETTINGS_ROUTE

/**
 * A top-level destination. The label is a string RESOURCE, not a literal: these are the most visible
 * words in the app, and they were once untranslatable.
 */
internal data class Destination(
    val route: String,
    @StringRes val label: Int,
    val icon: ImageVector,
)

/**
 * Every top-level destination, in the order they are presented. All eight are always reachable — on a
 * narrow window through the menu, on a wide one directly.
 */
internal val DESTINATIONS =
    listOf(
        Destination(HOME_ROUTE, R.string.nav_home, Icons.Filled.Home),
        Destination(RECALL_ROUTE, R.string.nav_recall, Icons.Filled.Search),
        Destination(KNOWLEDGE_ROUTE, R.string.nav_knowledge, Icons.Filled.Star),
        Destination(MIRROR_ROUTE, R.string.nav_mirror, Icons.Filled.Face),
        Destination(CONSUMED_ROUTE, R.string.nav_consumed, Icons.Filled.PlayArrow),
        Destination(CHALLENGE_ROUTE, R.string.nav_reflect, Icons.Filled.Refresh),
        Destination(OBSERVABILITY_ROUTE, R.string.nav_god_view, Icons.Filled.Info),
        Destination(SETTINGS_ROUTE, R.string.nav_settings, Icons.Filled.Settings),
    )

/**
 * How many destinations a bottom bar may carry before the rest move into the menu.
 *
 * Four, plus the menu button, is five slots — the documented Material 3 maximum. The previous layout
 * put all EIGHT in the bar, which is not merely crowded: `NavigationBar` divides its width evenly, so
 * eight items on a Galaxy Z Fold's 344dp cover screen are 43dp wide, under the 48dp minimum touch
 * target Android requires. The labels ("Knowledge", "God View") truncate to nothing at the same time,
 * which leaves a screen-reader user with the only usable labelling and everyone else guessing.
 */
private const val BOTTOM_BAR_SLOTS = 4

/**
 * The destinations that earn a permanent slot on a phone: the ones a user opens on an ordinary day.
 *
 * The four left out are not lesser features, they are less frequent ones — Consumed is a verification
 * log, Reflect is weekly by design (its screens are the Weekly review and the recall challenge), God
 * View is diagnostics, Settings is configuration. Each stays one tap away behind the menu, and the
 * menu lists all eight so it reads as a complete map rather than a leftovers drawer.
 */
internal val PRIMARY_DESTINATIONS = DESTINATIONS.take(BOTTOM_BAR_SLOTS)
