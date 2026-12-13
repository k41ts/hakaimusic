package com.hakai.music.presentation.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.hakai.music.R

/**
 * Silkscreen carries the retro wordmark voice from the visual reference. It is a low-resolution
 * bitmap-style face, so it is reserved for short display strings; everything a user has to read
 * in volume stays on the platform sans for legibility and font scaling.
 */
val PixelFontFamily = FontFamily(
    Font(R.font.silkscreen_regular, FontWeight.Normal),
    Font(R.font.silkscreen_bold, FontWeight.Bold),
)

private val Sans = FontFamily.SansSerif

/** Monochrome keeps the pixel wordmark for display sizes. */
val MonochromeTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = PixelFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 42.sp,
        letterSpacing = 0.sp,
    ),
    displayMedium = TextStyle(
        fontFamily = PixelFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 34.sp,
    ),
    displaySmall = TextStyle(
        fontFamily = PixelFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 18.sp,
        lineHeight = 26.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = PixelFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.5.sp,
    ),
)

/**
 * Aurora has no display face of its own: the reference is set entirely in a clean sans, and the
 * pixel wordmark would fight the soft, rounded surfaces around it.
 */
val AuroraTypography = MonochromeTypography.copy(
    displayLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 38.sp,
    ),
    displayMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 34.sp,
    ),
    displaySmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 26.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.3.sp,
    ),
)

/**
 * The Aurora wordmark.
 *
 * Light weight with generous tracking, set a little smaller than a heading would be. The width is
 * what carries it: letters given room read as a mark, where the same word set tight and heavy reads
 * as a title and competes with the gradient behind it. `em`-based tracking so the spacing scales
 * with the user's font size instead of drifting apart at large accessibility settings.
 */
val AuroraWordmark = TextStyle(
    fontFamily = Sans,
    // Normal rather than Light: the mark sits on a saturated gradient, and hairline strokes lose
    // too much of their contrast against the pink end of it.
    fontWeight = FontWeight.Normal,
    fontSize = 22.sp,
    lineHeight = 30.sp,
    letterSpacing = 0.42.em,
)

/** Monochrome keeps its pixel face: there, the wordmark *is* the theme. */
val MonochromeWordmark = MonochromeTypography.displayLarge

/**
 * Stage: the sans throughout, sized to the web app (14 body, 16 section, 24 page title), with the
 * pixel face kept for the wordmark alone.
 */
val StageTypography = AuroraTypography.copy(
    displayLarge = AuroraTypography.displayLarge.copy(fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.5).sp),
    headlineMedium = AuroraTypography.headlineMedium.copy(fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 30.sp),
    titleLarge = AuroraTypography.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 24.sp),
    titleMedium = AuroraTypography.titleMedium.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
    bodyMedium = AuroraTypography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp),
)

/** HAKAI in the sans, black weight and wide tracking: a mark, not a heading. */
val StageWordmark = TextStyle(
    fontFamily = Sans,
    fontWeight = FontWeight.Black,
    fontSize = 21.sp,
    lineHeight = 26.sp,
    letterSpacing = 0.2.em,
)
