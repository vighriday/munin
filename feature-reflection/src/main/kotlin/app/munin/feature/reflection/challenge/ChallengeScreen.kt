package app.munin.feature.reflection.challenge

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.BorderStroke
import app.munin.core.ui.theme.MuninShape
import app.munin.core.ui.component.Panel
import app.munin.core.ui.component.MuninTopBar
import app.munin.core.ui.component.SecondaryButton
import app.munin.core.ui.component.PrimaryButton
import app.munin.core.ui.component.QuietButton
import app.munin.core.ui.theme.MuninTheme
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

@Composable
internal fun ChallengeContent(
    state: ChallengeUiState,
    onAnswer: (Int) -> Unit,
    onNext: () -> Unit,
    onOpenSource: (String) -> Unit,
) {
    Scaffold(topBar = { MuninTopBar(stringResource(R.string.challenge_title)) }) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                state.loading -> Hint(stringResource(R.string.challenge_loading))
                state.isEmpty ->
                    Hint(stringResource(R.string.challenge_insufficient))
                state.finished ->
                    Text(
                        stringResource(R.string.challenge_score, state.score, state.questions.size),
                        style = MaterialTheme.typography.displaySmall,
                    )
                else -> {
                    val q = state.current!!
                    Progress(state.currentIndex, state.questions.size)
                    Text(
                        stringResource(
                            R.string.challenge_question_progress,
                            state.currentIndex + 1,
                            state.questions.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MuninTheme.colors.inkFaint,
                    )
                    Text(q.prompt, style = MaterialTheme.typography.headlineMedium)
                    // Names what worded the question: a model on this phone, or Munin's rules.
                    ProvenanceChip(AiOutputSource(q.phrasedBy, q.phrasedByModel, reasons = q.phrasingReasons))
                    val chosen = state.answeredCurrent
                    q.options.forEachIndexed { i, option ->
                        val revealed = chosen != null
                        val outcome =
                            when {
                                !revealed -> Outcome.OPEN
                                i == q.correctIndex -> Outcome.RIGHT
                                i == chosen -> Outcome.WRONG
                                else -> Outcome.OTHER
                            }
                        OptionRow(onClick = { onAnswer(i) }, outcome = outcome) {
                            val marker =
                                when (outcome) {
                                    Outcome.RIGHT -> "  ✓"
                                    Outcome.WRONG -> "  ✗"
                                    else -> ""
                                }
                            Text(option + marker, style = MaterialTheme.typography.bodyLarge)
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
                            style = MaterialTheme.typography.titleMedium,
                            color = if (correct) MuninTheme.colors.ink else MuninTheme.colors.danger,
                        )
                        QuietButton(
                            onClick = { onOpenSource(q.sourceMemoryId.value) },
                        ) { Text(stringResource(R.string.challenge_see_source)) }
                        if (state.currentIndex < state.questions.lastIndex) {
                            PrimaryButton(onClick = onNext) { Text(stringResource(R.string.challenge_next)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Panel {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MuninTheme.colors.inkSoft,
        )
    }
}

/** Where an option stands once the question is answered. */
private enum class Outcome { OPEN, RIGHT, WRONG, OTHER }

/**
 * One answer, a framed row. Before an answer every row is a button; after, the right one is inked
 * in and a wrong pick is marked in the danger color, and none can be pressed again.
 */
@Composable
private fun OptionRow(
    onClick: () -> Unit,
    outcome: Outcome,
    content: @Composable () -> Unit,
) {
    val colors = MuninTheme.colors
    val (fill, frame, width) =
        when (outcome) {
            Outcome.OPEN -> Triple(colors.surface, colors.lineStrong, 1.dp)
            Outcome.RIGHT -> Triple(colors.well, colors.ink, 2.dp)
            Outcome.WRONG -> Triple(colors.dangerWash, colors.danger, 1.dp)
            Outcome.OTHER -> Triple(colors.surface, colors.line, 1.dp)
        }
    Surface(
        onClick = onClick,
        enabled = outcome == Outcome.OPEN,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).semantics { role = Role.Button },
        shape = MuninShape.control,
        color = fill,
        contentColor = if (outcome == Outcome.WRONG) colors.danger else colors.ink,
        border = BorderStroke(width, frame),
    ) {
        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) { content() }
    }
}

/** Steps through the challenge: answered in ink, the current one faint, the rest a hairline. */
@Composable
private fun Progress(
    current: Int,
    total: Int,
) {
    val colors = MuninTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        repeat(total) { i ->
            val tone =
                when {
                    i < current -> colors.ink
                    i == current -> colors.inkFaint
                    else -> colors.line
                }
            Box(Modifier.weight(1f).height(3.dp).background(tone))
        }
    }
}
