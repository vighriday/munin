package app.munin.feature.home

import app.munin.core.model.Card
import app.munin.vault.CatchUpProgress

/** MVI state for the Home screen. Immutable; rendered by `HomeScreen`. */
data class HomeUiState(
    val memoryCount: Int = 0,
    val recent: List<MemorySummary> = emptyList(),
    val loading: Boolean = true,
    // Daily briefing: today's count, top topics, fresh Cards, one Mirror insight.
    val todayCount: Int = 0,
    val topTopics: List<String> = emptyList(),
    val freshCards: List<Card> = emptyList(),
    val mirrorInsight: String? = null,
    // True once after a fresh vault replaced one whose key could no longer be read.
    val freshVault: Boolean = false,
    // The foreground catch-up reading the reels the background left waiting.
    val catchUp: CatchUpProgress = CatchUpProgress(),
)

/** A minimal, presentation-ready projection of a Memory Object for the list. */
data class MemorySummary(
    val id: String,
    val title: String,
    val sourceApp: String,
    /** One of the sample reels: the row carries the Sample chip in place of an app name. */
    val isSample: Boolean = false,
)
