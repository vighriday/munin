package app.munin.core.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/**
 * Munin's palette, the same tokens the web app and the site use. Neutral paper and ink carry the
 * interface. Blue means one thing, that something stayed on this device, and amber means one
 * thing, that something left it, so neither is ever used as decoration.
 */
@Immutable
data class MuninColors(
    /** The page itself. */
    val canvas: Color,
    /** A panel that sits on the page, such as a card or a dialog. */
    val surface: Color,
    /** A recessed area: a selected row, a tag, a bar's track. */
    val well: Color,
    val ink: Color,
    /** Body prose and secondary text. */
    val inkSoft: Color,
    /** Metadata, captions and empty states. */
    val inkFaint: Color,
    /** Text and icons on a solid ink fill. */
    val onInk: Color,
    /** A hairline rule or a panel's frame. */
    val line: Color,
    /** The frame of a control. */
    val lineStrong: Color,
    /** Text that says something stayed on this device. */
    val stayed: Color,
    /** A dot, icon or bar that says something stayed on this device. */
    val stayedMark: Color,
    val stayedWash: Color,
    /** Text that says something left this device. */
    val left: Color,
    /** A dot, icon or bar that says something left this device. */
    val leftMark: Color,
    val leftWash: Color,
    val danger: Color,
    val dangerWash: Color,
)

internal val LightMuninColors =
    MuninColors(
        canvas = Color(0xFFFAF9FB),
        surface = Color(0xFFFFFFFF),
        well = Color(0xFFF3F2F5),
        ink = Color(0xFF18191B),
        inkSoft = Color(0xFF4A4D54),
        inkFaint = Color(0xFF676A73),
        onInk = Color(0xFFFFFFFF),
        line = Color(0xFFE6E4EA),
        lineStrong = Color(0xFFC4C5D8),
        stayed = Color(0xFF1C41E2),
        stayedMark = Color(0xFF3F5EFB),
        stayedWash = Color(0xFF3F5EFB).copy(alpha = 0.08f),
        left = Color(0xFFA84B05),
        leftMark = Color(0xFFD97706),
        leftWash = Color(0xFFD97706).copy(alpha = 0.10f),
        danger = Color(0xFFBA1A1A),
        dangerWash = Color(0xFFBA1A1A).copy(alpha = 0.07f),
    )

internal val DarkMuninColors =
    MuninColors(
        canvas = Color(0xFF141517),
        surface = Color(0xFF1C1D20),
        well = Color(0xFF26272B),
        ink = Color(0xFFF4F3F6),
        inkSoft = Color(0xFFC2C3CB),
        inkFaint = Color(0xFF9698A2),
        onInk = Color(0xFF141517),
        line = Color(0xFF2E2F34),
        lineStrong = Color(0xFF4A4C55),
        stayed = Color(0xFFAEBBFF),
        stayedMark = Color(0xFF7E92FF),
        stayedWash = Color(0xFF7E92FF).copy(alpha = 0.13f),
        left = Color(0xFFFFB86B),
        leftMark = Color(0xFFF59E0B),
        leftWash = Color(0xFFF59E0B).copy(alpha = 0.13f),
        danger = Color(0xFFFFB4AB),
        dangerWash = Color(0xFFFFB4AB).copy(alpha = 0.11f),
    )

/** The palette in effect. Defaults to light, so a component previewed or tested alone still has one. */
val LocalMuninColors = staticCompositionLocalOf { LightMuninColors }

/**
 * Material's roles, filled from the palette so stock components read as Munin's. The primary role is
 * solid ink, not a brand hue: blue and amber are kept for where data went. Every container a stock
 * component draws on is the plain surface, so nothing is tinted by elevation.
 */
internal fun MuninColors.toColorScheme(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = ink,
        onPrimary = onInk,
        primaryContainer = well,
        onPrimaryContainer = ink,
        inversePrimary = canvas,
        secondary = inkSoft,
        onSecondary = onInk,
        secondaryContainer = line,
        onSecondaryContainer = ink,
        tertiary = inkFaint,
        onTertiary = onInk,
        tertiaryContainer = well,
        onTertiaryContainer = ink,
        background = canvas,
        onBackground = ink,
        surface = canvas,
        onSurface = ink,
        surfaceVariant = well,
        onSurfaceVariant = inkSoft,
        surfaceTint = Color.Transparent,
        inverseSurface = ink,
        inverseOnSurface = canvas,
        error = danger,
        onError = onInk,
        errorContainer = dangerWash.compositeOver(canvas),
        onErrorContainer = danger,
        outline = inkFaint,
        outlineVariant = line,
        surfaceBright = canvas,
        surfaceDim = well,
        surfaceContainerLowest = surface,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surface,
        surfaceContainerHighest = well,
    )
}
