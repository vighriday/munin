package app.munin.feature.knowledge.creator

import app.munin.core.model.CreatorPage

/**
 * Creator screen state. Starts [loading]; resolves to a [CreatorPage] (which may itself be empty when
 * a creator has no memories — an honest zero, not an error).
 */
data class CreatorUiState(
    val loading: Boolean = true,
    val page: CreatorPage? = null,
)
