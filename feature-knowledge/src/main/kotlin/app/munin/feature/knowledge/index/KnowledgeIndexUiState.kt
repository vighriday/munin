package app.munin.feature.knowledge.index

/**
 * Knowledge index (top-level tab) state. Two lists to drill into — the distinct [creators] and
 * [topics] the user has watched. Starts [loading]; both lists may be empty (an honest "nothing yet").
 */
data class KnowledgeIndexUiState(
    val loading: Boolean = true,
    val creators: List<String> = emptyList(),
    val topics: List<String> = emptyList(),
    /** T1 read-only suggest-taps — dismissible hints, never actions. */
    val suggestions: List<app.munin.vault.Suggestion> = emptyList(),
)
