package app.munin.feature.knowledge.card

import app.munin.core.model.Card

/**
 * Card screen state. Starts [loading]; resolves to either a present [card] or an honest [notFound]
 * (the memory had no persisted `card_field` rows). notFound is a first-class state, never faked as an
 * empty Card.
 *
 * The deletion fields back the user's only route to removing a memory. [deleted] is
 * kept as its own state rather than navigating away on success, so the user is told the thing they
 * asked for actually happened instead of being dropped on a previous screen to infer it.
 */
data class CardUiState(
    val loading: Boolean = true,
    val card: Card? = null,
    val notFound: Boolean = false,
    val confirmingDelete: Boolean = false,
    val deleting: Boolean = false,
    val deleted: Boolean = false,
    val deleteFailed: Boolean = false,
    /** How many values on this memory the user has rejected. Drives the "N hidden — Restore" line. */
    val rejectedCount: Int = 0,
)
