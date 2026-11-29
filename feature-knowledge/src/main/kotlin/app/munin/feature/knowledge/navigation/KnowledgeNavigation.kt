package app.munin.feature.knowledge.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import app.munin.feature.knowledge.card.CardScreen
import app.munin.feature.knowledge.card.CardSource
import app.munin.feature.knowledge.creator.CreatorScreen
import app.munin.feature.knowledge.index.KnowledgeIndexScreen
import app.munin.feature.knowledge.revisit.RevisitScreen
import app.munin.feature.knowledge.topic.TopicScreen

/**
 * Knowledge surface routes. [KNOWLEDGE_ROUTE] is the top-level index tab; the rest are typed-arg
 * drill-down destinations. Each drill-down declares its `navArgument` (String) so the arg lands in the
 * screen's ViewModel `SavedStateHandle` — the screen extensions never parse args themselves.
 */
const val KNOWLEDGE_ROUTE = "knowledge"
const val CARD_ROUTE = "card/{memoryId}"
const val CREATOR_ROUTE = "creator/{handle}"
const val TOPIC_ROUTE = "topic/{topic}"
const val REVISIT_ROUTE = "revisit"

/** The top-level Knowledge index tab: creator + topic chips that drill into their pages. */
fun NavGraphBuilder.knowledgeScreen(
    onOpenCreator: (String) -> Unit,
    onOpenTopic: (String) -> Unit,
    onOpenRoute: (String) -> Unit,
) {
    composable(KNOWLEDGE_ROUTE) {
        KnowledgeIndexScreen(
            onOpenCreator = onOpenCreator,
            onOpenTopic = onOpenTopic,
            onOpenRoute = onOpenRoute,
        )
    }
}

/** The Card drill-down (`card/{memoryId}`) — its source link fires [onOpenSource] with where it was watched. */
fun NavGraphBuilder.cardScreen(onOpenSource: (CardSource) -> Unit) {
    composable(
        route = CARD_ROUTE,
        arguments = listOf(navArgument("memoryId") { type = NavType.StringType }),
    ) {
        CardScreen(onOpenSource = onOpenSource)
    }
}

/** The Creator drill-down (`creator/{handle}`) — tapping a memory fires [onOpenCard] (memory id). */
fun NavGraphBuilder.creatorScreen(onOpenCard: (String) -> Unit) {
    composable(
        route = CREATOR_ROUTE,
        arguments = listOf(navArgument("handle") { type = NavType.StringType }),
    ) {
        CreatorScreen(onOpenCard = onOpenCard)
    }
}

/** The Topic drill-down (`topic/{topic}`) — tapping a memory fires [onOpenCard] (memory id). */
fun NavGraphBuilder.topicScreen(onOpenCard: (String) -> Unit) {
    composable(
        route = TOPIC_ROUTE,
        arguments = listOf(navArgument("topic") { type = NavType.StringType }),
    ) {
        TopicScreen(onOpenCard = onOpenCard)
    }
}

/** The auto-built Revisit queue (automation T2) — tapping an item fires [onOpenCard] (memory id). */
fun NavGraphBuilder.revisitScreen(onOpenCard: (String) -> Unit) {
    composable(REVISIT_ROUTE) { RevisitScreen(onOpenCard = onOpenCard) }
}
