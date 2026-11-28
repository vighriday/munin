package app.munin.core.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.munin.core.ui.R

// Munin's three faces, bundled as variable fonts from the Google Fonts repository (see NOTICE).
// They are never downloaded: Sealed mode has no network. Text in a script a face lacks, such as
// Hindi's Devanagari, falls back to the system's font for that script.

/** Plus Jakarta Sans sets the interface and body text. */
val MuninSans =
    FontFamily(
        Font(R.font.plus_jakarta_sans, FontWeight.Normal),
        Font(R.font.plus_jakarta_sans, FontWeight.Medium),
        Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
        Font(R.font.plus_jakarta_sans, FontWeight.Bold),
    )

/** JetBrains Mono sets hashes and byte counts, and nothing else. */
val MuninMono =
    FontFamily(
        Font(R.font.jetbrains_mono, FontWeight.Normal),
        Font(R.font.jetbrains_mono, FontWeight.Medium),
    )

/**
 * Newsreader sets display text and titles. It has an optical-size axis, cut for the size it is set
 * at, so each title size gets the cut drawn for it, as the browser picks it on the web.
 */
@OptIn(ExperimentalTextApi::class)
private fun newsreader(size: TextUnit): FontFamily {
    fun cut(weight: FontWeight) =
        Font(
            R.font.newsreader,
            weight,
            variationSettings =
                FontVariation.Settings(
                    FontVariation.weight(weight.weight),
                    FontVariation.Setting(OPTICAL_SIZE_AXIS, size.value.coerceIn(MIN_OPTICAL_SIZE, MAX_OPTICAL_SIZE)),
                ),
        )
    return FontFamily(cut(FontWeight.Normal), cut(FontWeight.Medium), cut(FontWeight.SemiBold))
}

private const val OPTICAL_SIZE_AXIS = "opsz"
private const val MIN_OPTICAL_SIZE = 6f
private const val MAX_OPTICAL_SIZE = 72f

private fun display(
    size: Int,
    lineHeight: Int,
    weight: FontWeight = FontWeight.Normal,
    tracking: Float = 0f,
) = TextStyle(
    fontFamily = newsreader(size.sp),
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.em,
)

private fun sans(
    size: Int,
    lineHeight: Int,
    weight: FontWeight = FontWeight.Normal,
    tracking: Float = 0f,
) = TextStyle(
    fontFamily = MuninSans,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.em,
)

/**
 * The type scale. Display, headline and the two larger title roles are Newsreader; everything a
 * control or a paragraph says is Plus Jakarta Sans. Nothing is set under 12sp.
 */
internal val MuninTypography =
    Typography(
        displayLarge = display(48, 52, tracking = -0.026f),
        displayMedium = display(40, 44, tracking = -0.024f),
        displaySmall = display(34, 38, tracking = -0.022f),
        headlineLarge = display(30, 36, tracking = -0.016f),
        headlineMedium = display(26, 32, tracking = -0.014f),
        headlineSmall = display(22, 28, tracking = -0.01f),
        titleLarge = display(20, 26, FontWeight.Medium, tracking = -0.005f),
        titleMedium = display(18, 24, FontWeight.Medium),
        titleSmall = sans(15, 20, FontWeight.SemiBold),
        bodyLarge = sans(16, 26),
        bodyMedium = sans(15, 23),
        bodySmall = sans(13, 19),
        labelLarge = sans(15, 20, FontWeight.Medium),
        labelMedium = sans(13, 18, FontWeight.Medium),
        labelSmall = sans(12, 16, FontWeight.Medium, tracking = 0.02f),
    )

/** Type outside Material's scale. */
object MuninType {
    /** A hash, a key fingerprint or a byte count. */
    val code =
        TextStyle(
            fontFamily = MuninMono,
            fontWeight = FontWeight.Normal,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontFeatureSettings = "tnum",
        )
}
