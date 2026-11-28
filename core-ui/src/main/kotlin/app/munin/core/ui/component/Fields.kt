package app.munin.core.ui.component

import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import app.munin.core.ui.theme.MuninTheme

/**
 * A text field on paper: a white inset framed by a hairline that turns to a sharp ink line on
 * focus, rather than a colored focus ring.
 */
@Composable
fun muninFieldColors(): TextFieldColors {
    val colors = MuninTheme.colors
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.ink,
        unfocusedTextColor = colors.ink,
        focusedContainerColor = colors.surface,
        unfocusedContainerColor = colors.surface,
        disabledContainerColor = colors.well,
        cursorColor = colors.ink,
        focusedBorderColor = colors.ink,
        unfocusedBorderColor = colors.lineStrong,
        focusedLabelColor = colors.ink,
        unfocusedLabelColor = colors.inkFaint,
        focusedPlaceholderColor = colors.inkFaint,
        unfocusedPlaceholderColor = colors.inkFaint,
        errorBorderColor = colors.danger,
        errorLabelColor = colors.danger,
        errorCursorColor = colors.danger,
    )
}
