package app.munin.feature.reflection.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import app.munin.feature.reflection.challenge.ChallengeScreen
import app.munin.feature.reflection.replay.ReplayScreen
import app.munin.feature.reflection.weekly.WeeklyScreen

const val CHALLENGE_ROUTE = "challenge"
const val WEEKLY_ROUTE = "weekly"
const val REPLAY_ROUTE = "replay/{sessionId}?reel={reel}"

/** The route that replays [sessionId], opening on [reel] (a memory id) when it is in the session. */
fun replayRoute(
    sessionId: String,
    reel: String? = null,
): String = if (reel == null) "replay/$sessionId" else "replay/$sessionId?reel=$reel"

/** The Recall Challenge — a top-level reflection destination. */
fun NavGraphBuilder.challengeScreen(onOpenSource: (String) -> Unit) {
    composable(CHALLENGE_ROUTE) { ChallengeScreen(onOpenSource = onOpenSource) }
}

/** The week-over-week comparison, opened from the Mirror. */
fun NavGraphBuilder.weeklyScreen() {
    composable(WEEKLY_ROUTE) { WeeklyScreen() }
}

/** Replay a session (drill-down, keyed by session id). */
fun NavGraphBuilder.replayScreen(onOpenSource: (String) -> Unit) {
    composable(
        REPLAY_ROUTE,
        arguments =
            listOf(
                navArgument("sessionId") { type = NavType.StringType },
                navArgument("reel") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
    ) { ReplayScreen(onOpenSource = onOpenSource) }
}
