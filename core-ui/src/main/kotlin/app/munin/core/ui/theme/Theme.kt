package app.munin.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.unit.dp

/**
 * The app's theme. Every screen is hosted inside it. It follows the system's light or dark setting
 * and never takes dynamic color from the wallpaper: Munin's colors carry meaning.
 */
@Composable
fun MuninTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkMuninColors else LightMuninColors
    CompositionLocalProvider(LocalMuninColors provides colors) {
        MaterialTheme(
            colorScheme = colors.toColorScheme(darkTheme),
            typography = MuninTypography,
            shapes = MuninShapes,
        ) {
            // Ink for text drawn straight on the window's canvas, outside any Surface, so a screen
            // without a Scaffold still reads in dark mode.
            CompositionLocalProvider(LocalContentColor provides colors.ink, content = content)
        }
    }
}

/** Reads Munin's tokens beside [MaterialTheme]'s. */
object MuninTheme {
    val colors: MuninColors
        @Composable
        @ReadOnlyComposable
        get() = LocalMuninColors.current
}

/** Small, architectural corners: 3dp for tags, 4dp for controls, 8dp for panels and dialogs. */
object MuninShape {
    val tag = RoundedCornerShape(3.dp)
    val control = RoundedCornerShape(4.dp)
    val panel = RoundedCornerShape(8.dp)
}

internal val MuninShapes =
    Shapes(
        extraSmall = MuninShape.control,
        small = MuninShape.control,
        medium = RoundedCornerShape(6.dp),
        large = MuninShape.panel,
        extraLarge = MuninShape.panel,
    )
