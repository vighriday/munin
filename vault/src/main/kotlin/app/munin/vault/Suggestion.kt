package app.munin.vault

/** The kind of pattern a T1 suggestion is about (automation T1). */
enum class SuggestionKind { REWATCHED_CREATOR, REVISIT_PILE, TOPIC_CLUSTER }

/**
 * A read-only suggestion Munin offers (automation T1) — it *notices a pattern and proposes*, it never acts.
 * [actionRoute] is where tapping the suggestion navigates INSIDE Munin (e.g. a creator page); it is a
 * hint, not an action, and never touches another app. The a11y service stays read-only.
 */
data class Suggestion(
    val kind: SuggestionKind,
    val text: String,
    val actionRoute: String?,
)
