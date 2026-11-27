package app.munin.feature.knowledge.index

import app.munin.core.ui.theme.MuninTheme
import app.munin.core.ui.component.SectionHeading
import app.munin.core.ui.component.QuietButton
import app.munin.core.ui.component.SecondaryButton
import app.munin.core.ui.component.Panel
import app.munin.core.ui.component.MuninTopBar
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import app.munin.feature.knowledge.R
import app.munin.feature.knowledge.ui.ClickableChips

/**
 * Knowledge — the top-level index tab. Two sections (Creators, Topics), each a wrapping row of chips;
 * tapping a chip drills into that creator's or topic's page via [onOpenCreator]/[onOpenTopic].
 */
@Composable
fun KnowledgeIndexScreen(
    onOpenCreator: (String) -> Unit,
    onOpenTopic: (String) -> Unit,
    onOpenRoute: (String) -> Unit,
    viewModel: KnowledgeIndexViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    KnowledgeIndexContent(state, onOpenCreator, onOpenTopic, onOpenRoute, viewModel::dismissSuggestion)
}

@Composable
internal fun KnowledgeIndexContent(
    state: KnowledgeIndexUiState,
    onOpenCreator: (String) -> Unit,
    onOpenTopic: (String) -> Unit,
    onOpenRoute: (String) -> Unit,
    onDismissSuggestion: (app.munin.vault.Suggestion) -> Unit,
) {
    Scaffold(topBar = { MuninTopBar(stringResource(R.string.knowledge_index_title)) }) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            // T1 suggest-taps: read-only hints Munin offers; the user acts or dismisses.
            state.suggestions.forEach { suggestion ->
                SuggestionCard(
                    text = suggestion.text,
                    onAct = { suggestion.actionRoute?.let(onOpenRoute) },
                    onDismiss = { onDismissSuggestion(suggestion) },
                )
            }
            when {
                state.loading -> Hint(stringResource(R.string.knowledge_loading))
                state.creators.isEmpty() && state.topics.isEmpty() ->
                    Hint(stringResource(R.string.knowledge_index_empty))
                else -> {
                    Section("Creators", state.creators, onOpenCreator)
                    Section("Topics", state.topics, onOpenTopic)
                }
            }
        }
    }
}

@Composable
private fun SuggestionCard(
    text: String,
    onAct: () -> Unit,
    onDismiss: () -> Unit,
) {
    Panel(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MuninTheme.colors.inkSoft)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(onClick = onAct) { Text(stringResource(R.string.knowledge_action_open)) }
            QuietButton(onClick = onDismiss) { Text(stringResource(R.string.knowledge_action_dismiss)) }
        }
    }
}

@Composable
private fun Section(
    title: String,
    labels: List<String>,
    onOpen: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeading(title)
        if (labels.isEmpty()) {
            Hint(stringResource(R.string.knowledge_none_yet))
        } else {
            ClickableChips(labels = labels, onClick = onOpen, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MuninTheme.colors.inkSoft,
    )
}
