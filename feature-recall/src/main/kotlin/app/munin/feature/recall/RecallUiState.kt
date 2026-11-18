package app.munin.feature.recall

import app.munin.core.model.MemoryObject

/**
 * A single Recall hit — the thin slice of the full result model this Recall surface needs: the
 * matched Memory Object, its fused RRF score, and an explainable [why] (which legs matched). The
 * richer result model (snippet, jumpToMoment) arrives with the deferred transcript/OCR work.
 */
data class RankedMemory(
    val memory: MemoryObject,
    val score: Float,
    val why: List<String>,
)

/**
 * Recall screen state. Backed by the hybrid engine: semantic + lexical +
 * behavioral + graph legs fused by RRF. [Status.Failed] is a FIRST-CLASS state so a search error is
 * shown honestly ("search hit a problem") instead of being silently indistinguishable from
 * [Status.Empty] (genuinely no matches).
 */
data class RecallUiState(
    val query: String = "",
    val status: Status = Status.Idle,
    val results: List<RankedMemory> = emptyList(),
) {
    enum class Status { Idle, Searching, Results, Empty, Failed }
}
