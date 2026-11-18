package app.munin.feature.observability

import app.munin.core.model.WatchSpan
import app.munin.vault.CaptureSession

/**
 * The "Consumed" panel state: capture sessions newest-first, each with the reels watched in it
 * (also newest-first). Grouped by app in the UI. One immutable value so the panel is a pure
 * function of state.
 */
data class ConsumedUiState(
    val groups: List<AppGroup> = emptyList(),
) {
    /** All sessions for one app, e.g. every Instagram sitting. */
    data class AppGroup(
        val appName: String,
        val sessions: List<SessionGroup>,
    )

    /** One session (timestamped block) and the reels watched during it. */
    data class SessionGroup(
        val session: CaptureSession,
        val reels: List<WatchSpan>,
    )
}
