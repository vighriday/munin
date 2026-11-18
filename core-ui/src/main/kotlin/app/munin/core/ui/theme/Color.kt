package app.munin.core.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

private val Indigo = Color(0xFF3B5BDB)
private val IndigoLight = Color(0xFF748FFC)
private val Slate = Color(0xFF1A1B1E)
private val Mist = Color(0xFFF1F3F5)

internal val LightColors =
    lightColorScheme(
        primary = Indigo,
        onPrimary = Color.White,
        secondary = Color(0xFF5C7CFA),
        background = Mist,
        surface = Color.White,
        onBackground = Slate,
        onSurface = Slate,
    )

internal val DarkColors =
    darkColorScheme(
        primary = IndigoLight,
        onPrimary = Slate,
        secondary = Color(0xFF91A7FF),
        background = Slate,
        surface = Color(0xFF25262B),
        onBackground = Mist,
        onSurface = Mist,
    )
