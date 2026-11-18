package app.munin.feature.reflection.challenge

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.feature.reflection.RecallChallenge
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ChallengeViewModel
    @Inject
    constructor(
        private val recallChallenge: RecallChallenge,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(ChallengeUiState())
        val uiState: StateFlow<ChallengeUiState> = _uiState.asStateFlow()

        init {
            load()
        }

        fun load() {
            _uiState.value = ChallengeUiState(loading = true)
            viewModelScope.launch {
                val questions = runCatching { recallChallenge.generate() }.getOrDefault(emptyList())
                _uiState.value = ChallengeUiState(loading = false, questions = questions)
            }
        }

        /** Record the chosen option for the current question and advance. Ignores a re-answer. */
        fun onAnswer(optionIndex: Int) {
            val state = _uiState.value
            val q = state.current ?: return
            if (state.answers.containsKey(state.currentIndex)) return
            val correct = optionIndex == q.correctIndex
            _uiState.value =
                state.copy(
                    answers = state.answers + (state.currentIndex to optionIndex),
                    score = state.score + if (correct) 1 else 0,
                )
        }

        fun next() {
            val state = _uiState.value
            if (state.currentIndex < state.questions.lastIndex) {
                _uiState.value = state.copy(currentIndex = state.currentIndex + 1)
            }
        }
    }
