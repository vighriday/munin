package app.munin.core.ui.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.munin.core.ui.R

/**
 * The "provenance is one tap away" affordance: a subtle text link taking the user back to
 * the source reel behind a Card. Every asserted claim keeps a receipt, and this is the tap to it.
 * Styled as a quiet primary link (not a prominent button) so it supports the content without shouting.
 */
@Composable
fun ProvenanceLink(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.provenance_from_this_reel),
) {
    TextButton(onClick = onClick, modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
