package app.munin.feature.recall

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject

/**
 * Recall ViewModel — the search surface over the Vault. Delegates to [RecallSearch],
 * which runs the full hybrid retrieval (semantic vector + lexical + behavioral legs, fused by RRF), not
 * the semantic leg alone. Typing updates
 * [uiState.query]; the query is debounced and each settled value runs [RecallSearch] off the main thread
 * (the Vault query already hops to IO for the Room scan).
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class RecallViewModel
    @Inject
    constructor(
        private val recallSearch: RecallSearch,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(RecallUiState())
        val uiState: StateFlow<RecallUiState> = _uiState.asStateFlow()

        init {
            // Debounced search pipeline: react to query changes, skip the initial empty emission,
            // and run the search for each settled, changed term.
            _uiState
                .map { it.query }
                .drop(1)
                .distinctUntilChanged()
                .debounce(DEBOUNCE_MS)
                .onEach { runSearch(it) }
                .launchIn(viewModelScope)
        }

        fun onQueryChange(text: String) {
            _uiState.value =
                _uiState.value.copy(
                    query = text,
                    status = if (text.isBlank()) RecallUiState.Status.Idle else _uiState.value.status,
                    results = if (text.isBlank()) emptyList() else _uiState.value.results,
                )
        }

        private suspend fun runSearch(query: String) {
            if (query.isBlank()) {
                _uiState.value = _uiState.value.copy(status = RecallUiState.Status.Idle, results = emptyList())
                return
            }
            _uiState.value = _uiState.value.copy(status = RecallUiState.Status.Searching)
            // A search failure is shown as its own state, not silently as "no results".
            val hits = runCatching { recallSearch.search(query) }.getOrNull()
            _uiState.value =
                when {
                    hits == null -> _uiState.value.copy(status = RecallUiState.Status.Failed, results = emptyList())
                    hits.isEmpty() -> _uiState.value.copy(status = RecallUiState.Status.Empty, results = emptyList())
                    else -> _uiState.value.copy(status = RecallUiState.Status.Results, results = hits)
                }
        }

        private companion object {
            const val DEBOUNCE_MS = 250L
        }
    }
