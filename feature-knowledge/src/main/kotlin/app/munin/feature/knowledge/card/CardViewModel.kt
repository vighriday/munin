package app.munin.feature.knowledge.card

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.munin.core.common.AppResult
import app.munin.core.model.MemoryId
import app.munin.vault.CardTranslator
import app.munin.vault.KnowledgeRepository
import app.munin.vault.RetentionEngine
import app.munin.vault.SampleReels
import app.munin.vault.TranslationResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Card ViewModel — loads a single reel's typed Card from the persisted `card_field` rows
 * ([KnowledgeRepository.card]). The `memoryId` drill-down arg is read from [SavedStateHandle]. A null
 * result becomes the honest [CardUiState.notFound] state rather than a fabricated empty Card.
 *
 * It also owns deletion. [RetentionEngine.hardDelete] removes the Memory Object and
 * every dependent row in one transaction and writes the deletion to the audit trail — that machinery
 * was complete and had **no caller anywhere**, so an app whose whole promise is that your data stays
 * yours gave you no way to remove a single memory of it.
 */
@HiltViewModel
class CardViewModel
    @Inject
    constructor(
        private val knowledge: KnowledgeRepository,
        private val retention: RetentionEngine,
        savedStateHandle: SavedStateHandle,
        private val translator: CardTranslator,
        private val samples: SampleReels,
    ) : ViewModel() {
        private val memoryId: String? = savedStateHandle[MEMORY_ID_ARG]

        private val _uiState = MutableStateFlow(CardUiState())
        val uiState: StateFlow<CardUiState> = _uiState.asStateFlow()

        init {
            load()
        }

        private fun load() {
            val id = memoryId
            if (id.isNullOrBlank()) {
                _uiState.value = CardUiState(loading = false, card = null, notFound = true)
                return
            }
            val state = _uiState.value
            if (state.deleted || state.deleting) return
            // Set this before launching so repeated Retry taps cannot start concurrent reads.
            _uiState.value =
                state.copy(
                    loading = true,
                    card = null,
                    notFound = false,
                    loadFailed = false,
                    rejectedCount = 0,
                    translatableLanguage = null,
                )
            viewModelScope.launch {
                try {
                    val target = MemoryId(id)
                    val card = knowledge.card(target)
                    val rejectedCount = knowledge.redactedFieldCount(target)
                    val language = if (card != null && card.translation == null) translatableLanguage(id) else null
                    val isSample = samples.isSample(target)
                    coroutineContext.ensureActive()
                    // A delayed read must never bring a deleted memory back onto the screen.
                    if (_uiState.value.deleted) return@launch
                    _uiState.value =
                        _uiState.value.copy(
                            loading = false,
                            card = card,
                            notFound = card == null,
                            loadFailed = false,
                            rejectedCount = rejectedCount,
                            translatableLanguage = language,
                            isSample = isSample,
                        )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    coroutineContext.ensureActive()
                    if (_uiState.value.deleted) return@launch
                    _uiState.value =
                        _uiState.value.copy(
                            loading = false,
                            card = null,
                            notFound = false,
                            loadFailed = true,
                            rejectedCount = 0,
                            translatableLanguage = null,
                        )
                }
            }
        }

        /** Retry only a failed initial snapshot read, leaving mutation outcomes to their own actions. */
        fun retryLoad() {
            val state = _uiState.value
            if (!state.loadFailed || state.loading) return
            if (state.deleting || state.deleted) return
            load()
        }

        private suspend fun translatableLanguage(id: String): String? =
            try {
                translator.sourceLanguage(MemoryId(id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }

        /** Translate the caption into English and show it beside the original. */
        fun translate() {
            val id = memoryId
            if (id.isNullOrBlank() || _uiState.value.translating) return
            _uiState.value = _uiState.value.copy(translating = true, translationUnavailable = false)
            viewModelScope.launch {
                val result =
                    try {
                        translator.translate(MemoryId(id))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        TranslationResult.UNAVAILABLE
                    }
                val card = knowledge.card(MemoryId(id))
                val stillUntranslated = card?.translation == null
                _uiState.value =
                    _uiState.value.copy(
                        card = card,
                        notFound = card == null,
                        translating = false,
                        translationUnavailable = result == TranslationResult.UNAVAILABLE,
                        translatableLanguage = _uiState.value.translatableLanguage.takeIf { stillUntranslated },
                    )
            }
        }

        /** Hide a value the user says is wrong, then re-read the Card so it disappears immediately. */
        fun rejectValue(
            fieldKey: String,
            value: String,
        ) {
            val id = memoryId
            if (id.isNullOrBlank()) return
            viewModelScope.launch {
                knowledge.redactField(MemoryId(id), fieldKey, value)
                reload(MemoryId(id))
            }
        }

        /** Undo every rejection on this memory. */
        fun restoreRejected() {
            val id = memoryId
            if (id.isNullOrBlank()) return
            viewModelScope.launch {
                knowledge.restoreRedactedFields(MemoryId(id))
                reload(MemoryId(id))
            }
        }

        private suspend fun reload(id: MemoryId) {
            val card = knowledge.card(id)
            _uiState.value =
                _uiState.value.copy(
                    card = card,
                    notFound = card == null,
                    rejectedCount = knowledge.redactedFieldCount(id),
                )
        }

        /** Ask for confirmation. Deletion is irreversible, so it is never one tap. */
        fun requestDelete() {
            if (memoryId.isNullOrBlank() || _uiState.value.deleting) return
            _uiState.value = _uiState.value.copy(confirmingDelete = true, deleteFailed = false)
        }

        fun cancelDelete() {
            _uiState.value = _uiState.value.copy(confirmingDelete = false)
        }

        /** Remove this memory and everything derived from it. */
        fun confirmDelete() {
            val id = memoryId
            if (id.isNullOrBlank() || _uiState.value.deleting) return
            _uiState.value = _uiState.value.copy(confirmingDelete = false, deleting = true, deleteFailed = false)
            viewModelScope.launch {
                val result =
                    try {
                        retention.hardDelete(MemoryId(id))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppResult.Failure(app.munin.core.common.MuninError.Storage("delete failed", e))
                    }
                _uiState.value =
                    when (result) {
                        // Say nothing was removed only when nothing was: a partial delete is not a
                        // possible outcome here, because the DAO does the whole cascade in one
                        // transaction.
                        is AppResult.Success -> _uiState.value.copy(deleting = false, deleted = true, card = null)
                        is AppResult.Failure -> _uiState.value.copy(deleting = false, deleteFailed = true)
                    }
            }
        }

        companion object {
            const val MEMORY_ID_ARG = "memoryId"
        }
    }
