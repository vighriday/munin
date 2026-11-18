package app.munin.feature.knowledge.entity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.model.EntityPage
import app.munin.feature.knowledge.R
import app.munin.feature.knowledge.ui.MemoryRow

/**
 * Entity — the graph-backed "memories mentioning this" view. HONEST SCOPE (📝): typed structured
 * fields per entity need a real entity table (a later phase), so today this page shows the entity
 * label, any memories the graph links (none until the graph-backed query lands), and says so plainly.
 * Tapping a memory drills into its Card via [onOpenCard].
 */
@Composable
fun EntityScreen(
    onOpenCard: (String) -> Unit,
    viewModel: EntityViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    EntityContent(state, onOpenCard)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntityContent(
    state: EntityUiState,
    onOpenCard: (String) -> Unit,
) {
    val title = state.page?.label?.takeIf { it.isNotBlank() } ?: "Entity"
    Scaffold(topBar = { TopAppBar(title = { Text(title) }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.loading -> Hint(stringResource(R.string.knowledge_loading))
                state.page == null -> Hint(stringResource(R.string.entity_none_selected))
                else -> EntityBody(state.page, onOpenCard)
            }
        }
    }
}

@Composable
private fun EntityBody(
    page: EntityPage,
    onOpenCard: (String) -> Unit,
) {
    Text(
        text = page.label.takeIf { it.isNotBlank() } ?: "Entity",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
    if (page.memories.isEmpty()) {
        // Honest deferral (📝): typed entity fields land with a real entity table in a later phase.
        Hint(stringResource(R.string.entity_pending))
    } else {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(page.memories, key = { it.id.value }) { memory ->
                MemoryRow(memory = memory, onClick = { onOpenCard(memory.id.value) })
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    )
}
