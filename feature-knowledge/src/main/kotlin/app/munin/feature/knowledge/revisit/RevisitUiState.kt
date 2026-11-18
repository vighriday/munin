package app.munin.feature.knowledge.revisit

import app.munin.vault.RevisitItem

/** State for the auto-built Revisit queue (automation T2). */
data class RevisitUiState(
    val loading: Boolean = true,
    val items: List<RevisitItem> = emptyList(),
) {
    val isEmpty: Boolean get() = !loading && items.isEmpty()
}
