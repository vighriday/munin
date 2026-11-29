package app.munin.feature.reflection.replay

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.core.model.SensitivityLevel
import app.munin.core.model.SessionId
import app.munin.vault.MemoryRepository
import app.munin.vault.WatchSpanRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Replays a past session as an annotated feed. Reads the session's spans in enter order and layers the
 * knowledge overlay (caption, creator, extracted takeaway, dwell) on each. No frame is stored, so pages
 * carry text and metadata only (see [ReplayScreen]). With a `reel` argument it opens on that reel.
 */
@HiltViewModel
class ReplayViewModel
    @Inject
    constructor(
        private val watchSpans: WatchSpanRepository,
        private val memories: MemoryRepository,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        private val sessionId: String = savedStateHandle.get<String>(ARG_SESSION_ID).orEmpty()
        private val startReel: String? = savedStateHandle.get<String>(ARG_REEL)?.takeIf { it.isNotBlank() }

        private val _uiState = MutableStateFlow(ReplayUiState())
        val uiState: StateFlow<ReplayUiState> = _uiState.asStateFlow()

        init {
            viewModelScope.launch {
                // A failed read has to land in a state the screen can render. Without this the state
                // stays at its `loading = true` default forever and the user sits on "Loading the
                // session…", which reads as the session being gone rather than momentarily
                // unreadable (the same first-class-failure rule as Recall).
                _uiState.value =
                    try {
                        val spans =
                            if (sessionId.isBlank()) emptyList() else watchSpans.forSession(SessionId(sessionId))
                        val pages =
                            spans.mapNotNull { span ->
                                // A span with no memory has no sensitivity verdict: extraction dropped
                                // it as EXCLUDED, or never finished. Fail closed and don't replay it.
                                val memory =
                                    span.memoryId?.let { memories.getById(it) } ?: return@mapNotNull null
                                // Sensitivity gate: a reel whose extracted memory
                                // is SENSITIVE/EXCLUDED (HEALTH/FINANCIAL/SEXUAL/MINOR) must not replay
                                // its caption or takeaway. Drop the page entirely rather than render
                                // redacted holes.
                                if (memory.sensitivityLevel >= SensitivityLevel.SENSITIVE) {
                                    return@mapNotNull null
                                }
                                ReplayPage(
                                    memoryId = span.memoryId?.value,
                                    creator = span.creatorHandle,
                                    caption = span.captionText,
                                    takeaway = memory.summary?.value,
                                    dwellMs = span.dwellMs,
                                )
                            }
                        val start = pages.indexOfFirst { it.memoryId == startReel }.coerceAtLeast(0)
                        ReplayUiState(loading = false, pages = pages, startPage = start)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Fail CLOSED: show nothing rather than a partially-built page list, which
                        // could otherwise slip past the sensitivity gate above.
                        ReplayUiState(loading = false, failed = true)
                    }
            }
        }

        companion object {
            const val ARG_SESSION_ID = "sessionId"
            const val ARG_REEL = "reel"
        }
    }
