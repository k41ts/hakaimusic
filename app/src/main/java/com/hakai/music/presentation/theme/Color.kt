package com.hakai.music.presentation.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * HakaiMusic is monochrome by design: hierarchy comes from contrast, weight and spacing,
 * never from hue. Accessibility state is always paired with an icon or label so that no
 * meaning depends on colour alone.
 */
internal object HakaiPalette {
    val Black = Color(0xFF000000)
    val Ink = Color(0xFF0B0B0B)
    val Charcoal = Color(0xFF151515)
    val Graphite = Color(0xFF1F1F1F)
    val Border = Color(0xFF2A2A2A)
    val Muted = Color(0xFFA1A1A1)
    val Bone = Color(0xFFE8E8E8)
    val White = Color(0xFFFFFFFF)

    val PaperBorder = Color(0xFFD8D8D8)
    val PaperMuted = Color(0xFF5E5E5E)
    val PaperSurface = Color(0xFFF2F2F2)
    val Paper = Color(0xFFFAFAFA)
}

internal val HakaiDarkColors = darkColorScheme(
    primary = HakaiPalette.White,
    onPrimary = HakaiPalette.Black,
    primaryContainer = HakaiPalette.Graphite,
    onPrimaryContainer = HakaiPalette.White,
    secondary = HakaiPalette.Bone,
    onSecondary = HakaiPalette.Black,
    secondaryContainer = HakaiPalette.Charcoal,
    onSecondaryContainer = HakaiPalette.Bone,
    tertiary = HakaiPalette.Muted,
    onTertiary = HakaiPalette.Black,
    background = HakaiPalette.Black,
    onBackground = HakaiPalette.White,
    surface = HakaiPalette.Ink,
    onSurface = HakaiPalette.White,
    surfaceVariant = HakaiPalette.Charcoal,
    onSurfaceVariant = HakaiPalette.Muted,
    surfaceContainer = HakaiPalette.Charcoal,
    surfaceContainerHigh = HakaiPalette.Graphite,
    outline = HakaiPalette.Border,
    outlineVariant = HakaiPalette.Graphite,
    error = HakaiPalette.White,
    onError = HakaiPalette.Black,
    errorContainer = HakaiPalette.Graphite,
    onErrorContainer = HakaiPalette.White,
    inverseSurface = HakaiPalette.White,
    inverseOnSurface = HakaiPalette.Black,
)

internal val HakaiLightColors = lightColorScheme(
    primary = HakaiPalette.Black,
    onPrimary = HakaiPalette.White,
    primaryContainer = HakaiPalette.PaperSurface,
    onPrimaryContainer = HakaiPalette.Black,
    secondary = HakaiPalette.Graphite,
    onSecondary = HakaiPalette.White,
    secondaryContainer = HakaiPalette.PaperSurface,
    onSecondaryContainer = HakaiPalette.Black,
    tertiary = HakaiPalette.PaperMuted,
    onTertiary = HakaiPalette.White,
    background = HakaiPalette.Paper,
    onBackground = HakaiPalette.Black,
    surface = HakaiPalette.White,
    onSurface = HakaiPalette.Black,
    surfaceVariant = HakaiPalette.PaperSurface,
    onSurfaceVariant = HakaiPalette.PaperMuted,
    surfaceContainer = HakaiPalette.PaperSurface,
    surfaceContainerHigh = Color(0xFFEAEAEA),
    outline = HakaiPalette.PaperBorder,
    outlineVariant = Color(0xFFE4E4E4),
    error = HakaiPalette.Black,
    onError = HakaiPalette.White,
    errorContainer = HakaiPalette.PaperSurface,
    onErrorContainer = HakaiPalette.Black,
    inverseSurface = HakaiPalette.Black,
    inverseOnSurface = HakaiPalette.White,
)
