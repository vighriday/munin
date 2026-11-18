package app.munin.feature.knowledge.entity

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import app.munin.core.model.EntityPage
import app.munin.core.model.NodeKind
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/**
 * Entity ViewModel — the graph-backed "memories mentioning this" view. HONEST SCOPE (📝): the
 * [KnowledgeRepository] exposes no `entityPage` query yet (typed entity fields need a real entity
 * table, a later phase), so this VM builds an [EntityPage] with the `label` arg and NO fabricated
 * memories. The screen explains the deferral. When the graph-backed query lands, this loads it here.
 */
@HiltViewModel
class EntityViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        private val label: String = savedStateHandle[LABEL_ARG] ?: ""

        private val _uiState =
            MutableStateFlow(
                EntityUiState(
                    loading = false,
                    page = EntityPage(label = label, kind = NodeKind.ENTITY, memories = emptyList()),
                ),
            )
        val uiState: StateFlow<EntityUiState> = _uiState.asStateFlow()

        companion object {
            const val LABEL_ARG = "label"
        }
    }
