package app.munin.feature.observability

import app.munin.core.model.WatchSpan
import app.munin.vault.CaptureSession

/**
 * Pure grouping of sessions + watch spans into the panel's app → session → reels shape.
 * Separated from the ViewModel so it is unit-testable with no Android:
 * given sessions and spans, it always yields the same grouped state.
 *
 * Rules: spans are bucketed to their session by `sessionId`; within a session, reels are
 * newest-first (by `enterAt`); sessions within an app are newest-first (by `startedAt`); apps
 * are ordered by their most-recent session. A session with no spans still shows (an active
 * sitting the user just started).
 */
internal object ConsumedGrouping {
    fun group(
        sessions: List<CaptureSession>,
        spans: List<WatchSpan>,
    ): ConsumedUiState {
        val spansBySession = spans.groupBy { it.sessionId.value }

        val sessionGroups =
            sessions.map { session ->
                ConsumedUiState.SessionGroup(
                    session = session,
                    reels = spansBySession[session.id.value].orEmpty().sortedByDescending { it.enterAt },
                )
            }

        val appGroups =
            sessionGroups
                .groupBy { it.session.sourceApp.name }
                .map { (app, groups) ->
                    ConsumedUiState.AppGroup(
                        appName = app,
                        sessions = groups.sortedByDescending { it.session.startedAtMs },
                    )
                }
                .sortedByDescending { group -> group.sessions.firstOrNull()?.session?.startedAtMs ?: 0L }

        return ConsumedUiState(groups = appGroups)
    }
}
