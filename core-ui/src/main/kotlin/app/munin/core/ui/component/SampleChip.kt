package app.munin.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.munin.core.ui.R

/**
 * Marks a sample reel: one of the synthetic reels loaded to try Munin, not something the person watched.
 * Shown wherever a sample reel is: its card, Home, Consumed and Recall.
 */
@Composable
fun SampleChip(modifier: Modifier = Modifier) {
    MutedPill(label = stringResource(R.string.sample_chip), modifier = modifier)
}

/**
 * [description] with the reel marked as a sample, for a row whose merged content description would
 * otherwise hide the chip from a screen reader.
 */
@Composable
fun sampleDescription(description: String): String = stringResource(R.string.sample_reel_description, description)
