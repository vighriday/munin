package app.munin.core.ui.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import app.munin.core.ui.R
import app.munin.core.ui.theme.MuninShape
import app.munin.core.ui.theme.MuninTheme

/**
 * The "provenance is one tap away" affordance: a subtle text link taking the user back to
 * the source reel behind a Card. Every asserted claim keeps a receipt, and this is the tap to it.
 * Styled as a quiet underlined link in ink (not a prominent button) so it supports the content
 * without shouting.
 */
@Composable
fun ProvenanceLink(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.provenance_from_this_reel),
) {
    TextButton(onClick = onClick, modifier = modifier, shape = MuninShape.control) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MuninTheme.colors.ink,
            textDecoration = TextDecoration.Underline,
        )
    }
}
