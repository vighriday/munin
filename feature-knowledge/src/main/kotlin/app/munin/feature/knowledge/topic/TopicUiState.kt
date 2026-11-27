package app.munin.feature.knowledge.topic

import app.munin.core.model.TopicPage

/**
 * Topic screen state. Starts [loading]; resolves to a [TopicPage], then [learned] is written from the
 * page's memories while [learning] is true. With no memory to learn from, [learned] stays null and the
 * screen leaves the section out rather than showing an empty primer.
 */
data class TopicUiState(
    val loading: Boolean = true,
    val page: TopicPage? = null,
    val learning: Boolean = false,
    val learned: TopicLearned? = null,
)
