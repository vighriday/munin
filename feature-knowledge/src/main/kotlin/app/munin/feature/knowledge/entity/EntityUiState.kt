package app.munin.feature.knowledge.entity

import app.munin.core.model.EntityPage

/**
 * Entity screen state. Today an entity is a graph node and the typed-entity-fields backing (a real
 * entity table + a repository query) is a later phase (📝). Until then [page] is an honestly-empty
 * [EntityPage] — the screen says so rather than fabricating structured fields.
 */
data class EntityUiState(
    val loading: Boolean = false,
    val page: EntityPage? = null,
)
