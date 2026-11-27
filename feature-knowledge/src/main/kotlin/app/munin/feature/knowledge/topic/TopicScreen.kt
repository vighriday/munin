package app.munin.feature.knowledge.topic

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.model.TopicPage
import app.munin.core.ui.component.ProvenanceChip
import app.munin.feature.knowledge.R
import app.munin.feature.knowledge.ui.LabelChips
import app.munin.feature.knowledge.ui.MemoryRow

/**
 * Topic — a subject clustered across many reels. Header (topic, memory count, contributing creators),
 * "What you've learned" (points written from these reels, each citing the reels it came from, with what
 * wrote them), then the memory list. Tapping a memory or a point drills into its Card via [onOpenCard].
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
    val title = state.page?.topic ?: stringResource(R.string.topic_title)
    Scaffold(topBar = { TopAppBar(title = { Text(title) }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.loading -> Hint(stringResource(R.string.knowledge_loading))
                state.page == null -> Hint(stringResource(R.string.topic_none_selected))
                else -> TopicBody(state.page, state, onOpenCard)
            }
        }
    }
}

@Composable
private fun TopicBody(
    page: TopicPage,
    state: TopicUiState,
    onOpenCard: (String) -> Unit,
) {
    TopicHeader(page)
    Learned(state, onOpenCard)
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
            text = pluralStringResource(R.plurals.topic_memory_count, page.memoryCount, page.memoryCount),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (page.creators.isNotEmpty()) {
            LabelChips(labels = page.creators, modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * "What you've learned": each point cites the reels it came from and opens the first of them. Left out
 * when none of the topic's reels has a takeaway, rather than showing an empty primer.
 */
@Composable
private fun Learned(
    state: TopicUiState,
    onOpenCard: (String) -> Unit,
) {
    val learned = state.learned
    if (learned == null && !state.learning) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag(TOPIC_LEARNED_TAG)) {
        Text(
            text = stringResource(R.string.topic_learned_title),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        if (learned == null) {
            Hint(stringResource(R.string.topic_learning))
            return@Column
        }
        learned.points.forEach { point ->
            val sources =
                pluralStringResource(R.plurals.topic_point_sources, point.sourceIds.size, point.sourceIds.size)
            Text(
                text = stringResource(R.string.topic_point, point.text, sources),
                style = MaterialTheme.typography.bodyMedium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onOpenCard(point.sourceIds.first()) }
                        .padding(vertical = 2.dp),
            )
        }
        ProvenanceChip(learned.source)
    }
}

/** Test handle for the "What you've learned" section. */
internal const val TOPIC_LEARNED_TAG = "topic_learned"

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
