package app.munin.feature.knowledge.revisit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.core.model.MemoryId
import app.munin.vault.RevisitQueue
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RevisitViewModel
    @Inject
    constructor(
        private val revisitQueue: RevisitQueue,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(RevisitUiState())
        val uiState: StateFlow<RevisitUiState> = _uiState.asStateFlow()

        init {
            load()
        }

        fun load() {
            _uiState.value = RevisitUiState(loading = true)
            viewModelScope.launch {
                _uiState.value = RevisitUiState(loading = false, items = revisitQueue.candidates())
            }
        }

        fun dismiss(id: MemoryId) = act(id) { revisitQueue.dismiss(id) }

        fun markReviewed(id: MemoryId) = act(id) { revisitQueue.markReviewed(id) }

        private fun act(
            id: MemoryId,
            block: suspend () -> Unit,
        ) {
            // Optimistically drop the item; the override is persisted so it won't re-surface.
            _uiState.value = _uiState.value.copy(items = _uiState.value.items.filterNot { it.memoryId == id })
            viewModelScope.launch { block() }
        }
    }
