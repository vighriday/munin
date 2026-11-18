package app.munin.feature.knowledge.topic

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
import app.munin.core.model.Asserted
import app.munin.core.model.TopicPage
import app.munin.feature.knowledge.R
import app.munin.feature.knowledge.ui.LabelChips
import app.munin.feature.knowledge.ui.MemoryRow

/**
 * Topic — a subject clustered across many reels. Header (topic, memory count, contributing creators),
 * a "what you've learned" digest (high-confidence fragments — or an honest Hint when there's nothing
 * assembled yet), then the memory list. Tapping a memory drills into its Card via [onOpenCard].
 */
@Composable
fun TopicScreen(
    onOpenCard: (String) -> Unit,
    viewModel: TopicViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    TopicContent(state, onOpenCard)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopicContent(
    state: TopicUiState,
    onOpenCard: (String) -> Unit,
) {
    val title = state.page?.topic ?: "Topic"
    Scaffold(topBar = { TopAppBar(title = { Text(title) }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.loading -> Hint(stringResource(R.string.knowledge_loading))
                state.page == null -> Hint(stringResource(R.string.topic_none_selected))
                else -> TopicBody(state.page, onOpenCard)
            }
        }
    }
}

@Composable
private fun TopicBody(
    page: TopicPage,
    onOpenCard: (String) -> Unit,
) {
    TopicHeader(page)
    Digest(page.digest)
    if (page.memories.isEmpty()) {
        Hint(stringResource(R.string.topic_empty))
    } else {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(page.memories, key = { it.id.value }) { memory ->
                MemoryRow(memory = memory, onClick = { onOpenCard(memory.id.value) })
            }
        }
    }
}

@Composable
private fun TopicHeader(page: TopicPage) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "${page.memoryCount} memories",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (page.creators.isNotEmpty()) {
            LabelChips(labels = page.creators, modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * "What you've learned" — the assembled primer. Renders each digest fragment that carries a value; an
 * empty digest is an honest absence, surfaced as a Hint rather than a fabricated summary.
 */
@Composable
private fun Digest(digest: List<Asserted<String>>) {
    val fragments = digest.mapNotNull { it.value }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "What you've learned",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (fragments.isEmpty()) {
            Hint(stringResource(R.string.topic_primer_pending))
        } else {
            fragments.forEach { fragment ->
                Text(text = "• $fragment", style = MaterialTheme.typography.bodyMedium)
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
    )
}
