package app.munin.feature.knowledge.topic

import app.munin.core.model.TopicPage

/**
 * Topic screen state. Starts [loading]; resolves to a [TopicPage]. The page's `digest` may be empty —
 * an honest "not enough learned yet", surfaced by the screen as a Hint rather than a fabricated primer.
 */
data class TopicUiState(
    val loading: Boolean = true,
    val page: TopicPage? = null,
)
