package app.munin.feature.knowledge.creator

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
import app.munin.core.model.CreatorPage
import app.munin.feature.knowledge.R
import app.munin.feature.knowledge.ui.LabelChips
import app.munin.feature.knowledge.ui.MemoryRow

/**
 * Creator — a dossier of everything one creator put in front of the user. Header (handle, display
 * name, memory count, the topics they cover as chips) over a list of their memories; tapping a memory
 * drills into that reel's Card via [onOpenCard] (the memory id).
 */
@Composable
fun CreatorScreen(
    onOpenCard: (String) -> Unit,
    viewModel: CreatorViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    CreatorContent(state, onOpenCard)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreatorContent(
    state: CreatorUiState,
    onOpenCard: (String) -> Unit,
) {
    val title = state.page?.displayName ?: state.page?.handle ?: "Creator"
    Scaffold(topBar = { TopAppBar(title = { Text(title) }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.loading -> Hint(stringResource(R.string.knowledge_loading))
                state.page == null -> Hint(stringResource(R.string.creator_none_selected))
                else -> CreatorBody(state.page, onOpenCard)
            }
        }
    }
}

@Composable
private fun CreatorBody(
    page: CreatorPage,
    onOpenCard: (String) -> Unit,
) {
    CreatorHeader(page)
    if (page.memories.isEmpty()) {
        Hint(stringResource(R.string.creator_empty))
    } else {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(page.memories, key = { it.id.value }) { memory ->
                MemoryRow(memory = memory, onClick = { onOpenCard(memory.id.value) })
            }
        }
    }
}

@Composable
private fun CreatorHeader(page: CreatorPage) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = page.handle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "${page.memoryCount} memories",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (page.topics.isNotEmpty()) {
            LabelChips(labels = page.topics, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
