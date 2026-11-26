package app.munin.feature.reflection.challenge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.munin.core.ui.component.AiOutputSource
import app.munin.core.ui.component.ProvenanceChip
import app.munin.feature.reflection.R

/**
 * The Recall Challenge — active recall over confirmed facts (the review loop that
 * strengthens memory). Every answer reveals the truth AND a link back to the source reel. Only
 * high-confidence facts are tested, so the quiz never asks about something Munin isn't sure of.
 */
@Composable
fun ChallengeScreen(
    onOpenSource: (String) -> Unit,
    viewModel: ChallengeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ChallengeContent(state, viewModel::onAnswer, viewModel::next, onOpenSource)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChallengeContent(
    state: ChallengeUiState,
    onAnswer: (Int) -> Unit,
    onNext: () -> Unit,
    onOpenSource: (String) -> Unit,
) {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.challenge_title)) }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                state.loading -> Hint(stringResource(R.string.challenge_loading))
                state.isEmpty ->
                    Hint(stringResource(R.string.challenge_insufficient))
                state.finished ->
                    Text(
                        stringResource(R.string.challenge_score, state.score, state.questions.size),
                        style = MaterialTheme.typography.titleLarge,
                    )
                else -> {
                    val q = state.current!!
                    Text(
                        stringResource(
                            R.string.challenge_question_progress,
                            state.currentIndex + 1,
                            state.questions.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(q.prompt, style = MaterialTheme.typography.titleMedium)
                    // Names what worded the question: a model on this phone, or Munin's rules.
                    ProvenanceChip(AiOutputSource(q.phrasedBy, q.phrasedByModel, reasons = q.phrasingReasons))
                    val chosen = state.answeredCurrent
                    q.options.forEachIndexed { i, option ->
                        val revealed = chosen != null
                        OutlinedButton(
                            onClick = { onAnswer(i) },
                            enabled = !revealed,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val marker =
                                when {
                                    !revealed -> ""
                                    i == q.correctIndex -> "  ✓"
                                    i == chosen -> "  ✗"
                                    else -> ""
                                }
                            Text(option + marker)
                        }
                    }
                    if (chosen != null) {
                        val correct = chosen == q.correctIndex
                        Text(
                            if (correct) {
                                stringResource(
                                    R.string.challenge_correct,
                                )
                            } else {
                                stringResource(R.string.challenge_incorrect, q.options[q.correctIndex])
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        TextButton(
                            onClick = { onOpenSource(q.sourceMemoryId.value) },
                        ) { Text(stringResource(R.string.challenge_see_source)) }
                        if (state.currentIndex < state.questions.lastIndex) {
                            Button(onClick = onNext) { Text(stringResource(R.string.challenge_next)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = text,
            modifier = Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
