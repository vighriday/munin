package app.munin.core.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.munin.core.ui.theme.MuninShape
import app.munin.core.ui.theme.MuninTheme

private val ButtonPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
private val ButtonMinHeight = 44.dp

/** The one action a screen leads with: solid ink, square-cornered, no shadow. */
@Composable
fun PrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MuninTheme.colors
    Button(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = ButtonMinHeight),
        enabled = enabled,
        shape = MuninShape.control,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = colors.ink,
                contentColor = colors.onInk,
                disabledContainerColor = colors.well,
                disabledContentColor = colors.inkFaint,
            ),
        elevation = null,
        contentPadding = ButtonPadding,
        content = content,
    )
}

/** Any other action: a hairline frame around ink text. */
@Composable
fun SecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MuninTheme.colors
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = ButtonMinHeight),
        enabled = enabled,
        shape = MuninShape.control,
        colors =
            ButtonDefaults.outlinedButtonColors(
                containerColor = Color.Transparent,
                contentColor = colors.ink,
                disabledContainerColor = colors.well,
                disabledContentColor = colors.inkFaint,
            ),
        border = BorderStroke(1.dp, if (enabled) colors.lineStrong else colors.line),
        contentPadding = ButtonPadding,
        content = content,
    )
}

/** An action that destroys something, such as erasing the vault: danger-colored frame and text. */
@Composable
fun DangerButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MuninTheme.colors
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = ButtonMinHeight),
        enabled = enabled,
        shape = MuninShape.control,
        colors =
            ButtonDefaults.outlinedButtonColors(
                containerColor = Color.Transparent,
                contentColor = colors.danger,
                disabledContainerColor = colors.well,
                disabledContentColor = colors.inkFaint,
            ),
        border = BorderStroke(1.dp, if (enabled) colors.danger else colors.line),
        contentPadding = ButtonPadding,
        content = content,
    )
}

/** A text-only action, for the lesser choice beside a button or inside a row. */
@Composable
fun QuietButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MuninTheme.colors
    TextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = MuninShape.control,
        colors =
            ButtonDefaults.textButtonColors(
                contentColor = colors.ink,
                disabledContentColor = colors.inkFaint,
            ),
        content = content,
    )
}
