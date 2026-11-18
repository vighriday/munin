package app.munin.feature.knowledge.topic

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
 * Topic ViewModel — clusters a subject across every reel whose `topic` matches, via
 * [KnowledgeRepository.topicPage], keyed by the `topic` drill-down arg from [SavedStateHandle].
 */
@HiltViewModel
class TopicViewModel
    @Inject
    constructor(
        private val knowledge: KnowledgeRepository,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        private val topic: String? = savedStateHandle[TOPIC_ARG]

        private val _uiState = MutableStateFlow(TopicUiState())
        val uiState: StateFlow<TopicUiState> = _uiState.asStateFlow()

        init {
            load()
        }

        private fun load() {
            val topic = topic
            if (topic.isNullOrBlank()) {
                _uiState.value = TopicUiState(loading = false, page = null)
                return
            }
            viewModelScope.launch {
                val page = knowledge.topicPage(topic)
                _uiState.value = TopicUiState(loading = false, page = page)
            }
        }

        companion object {
            const val TOPIC_ARG = "topic"
        }
    }
