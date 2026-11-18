package app.munin.feature.knowledge.creator

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.vault.KnowledgeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Creator ViewModel — aggregates everything one creator put in front of the user via
 * [KnowledgeRepository.creatorPage], keyed by the `handle` drill-down arg from [SavedStateHandle].
 */
@HiltViewModel
class CreatorViewModel
    @Inject
    constructor(
        private val knowledge: KnowledgeRepository,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        private val handle: String? = savedStateHandle[HANDLE_ARG]

        private val _uiState = MutableStateFlow(CreatorUiState())
        val uiState: StateFlow<CreatorUiState> = _uiState.asStateFlow()

        init {
            load()
        }

        private fun load() {
            val handle = handle
            if (handle.isNullOrBlank()) {
                _uiState.value = CreatorUiState(loading = false, page = null)
                return
            }
            viewModelScope.launch {
                val page = knowledge.creatorPage(handle)
                _uiState.value = CreatorUiState(loading = false, page = page)
            }
        }

        companion object {
            const val HANDLE_ARG = "handle"
        }
    }
