package app.munin.feature.mirror

/** UI state for the Attention Mirror. Loading → Empty (no spans yet) or Ready(report). */
sealed interface MirrorUiState {
    data object Loading : MirrorUiState

    data object Empty : MirrorUiState

    data class Ready(val report: MirrorReport) : MirrorUiState
}
