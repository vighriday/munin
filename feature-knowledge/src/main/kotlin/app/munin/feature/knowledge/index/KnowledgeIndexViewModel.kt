package app.munin.feature.knowledge.index

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.vault.KnowledgeRepository
import app.munin.vault.Suggestion
import app.munin.vault.SuggestionEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Knowledge index ViewModel — the top-level tab. Loads the distinct creator handles + topics the user
 * has watched ([KnowledgeRepository.observeCreators]/[observeTopics]) so each can be a chip that drills
 * into its own page.
 */
@HiltViewModel
class KnowledgeIndexViewModel
    @Inject
    constructor(
        private val knowledge: KnowledgeRepository,
        private val suggestionEngine: SuggestionEngine,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(KnowledgeIndexUiState())
        val uiState: StateFlow<KnowledgeIndexUiState> = _uiState.asStateFlow()

        /** T1 suggestions the user has dismissed this session (kept out of the rendered list). */
        private val dismissed = mutableSetOf<Suggestion>()

        init {
            load()
        }

        private fun load() {
            viewModelScope.launch {
                val creators = knowledge.observeCreators()
                val topics = knowledge.observeTopics()
                val suggestions = runCatching { suggestionEngine.suggestions() }.getOrDefault(emptyList())
                _uiState.value =
                    KnowledgeIndexUiState(
                        loading = false,
                        creators = creators,
                        topics = topics,
                        suggestions = suggestions.filterNot { it in dismissed },
                    )
            }
        }

        /** Dismiss a T1 suggestion — it's only a hint, so this just hides it (nothing else happens). */
        fun dismissSuggestion(suggestion: Suggestion) {
            dismissed += suggestion
            _uiState.value =
                _uiState.value.copy(suggestions = _uiState.value.suggestions.filterNot { it == suggestion })
        }
    }
