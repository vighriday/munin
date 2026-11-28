package app.munin.feature.knowledge.card

import app.munin.core.model.Card

/**
 * Card screen state. Starts [loading]; resolves to a present [card], an honest [notFound]
 * (the memory had no persisted `card_field` rows), or [loadFailed] when the snapshot could not be read.
 * A read failure is never presented as an empty Card.
 *
 * The deletion fields back the user's only route to removing a memory. [deleted] is
 * kept as its own state rather than navigating away on success, so the user is told the thing they
 * asked for actually happened instead of being dropped on a previous screen to infer it.
 */
data class CardUiState(
    val loading: Boolean = true,
    val card: Card? = null,
    val notFound: Boolean = false,
    val loadFailed: Boolean = false,
    /** The memory is one of the sample reels, so the card carries the Sample chip. */
    val isSample: Boolean = false,
    val confirmingDelete: Boolean = false,
    val deleting: Boolean = false,
    val deleted: Boolean = false,
    val deleteFailed: Boolean = false,
    /** How many values on this memory the user has rejected. Drives the "N hidden — Restore" line. */
    val rejectedCount: Int = 0,
    /** The caption's language when it isn't English and has no translation yet: shows Translate. */
    val translatableLanguage: String? = null,
    val translating: Boolean = false,
    /** The last Translate found no engine that could translate the caption. */
    val translationUnavailable: Boolean = false,
)
