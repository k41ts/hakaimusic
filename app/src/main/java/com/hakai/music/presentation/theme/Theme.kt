package com.hakai.music.presentation.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT,
}

/** Spacing scale. Keeping it in one place is what makes the layout feel systematic. */
data class HakaiSpacing(
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val screenPadding: Dp = 16.dp,
    val minTouchTarget: Dp = 48.dp,
)

val LocalHakaiSpacing = staticCompositionLocalOf { HakaiSpacing() }

/** True when the current scheme is the dark one; used by surfaces that draw their own borders. */
val LocalIsDarkTheme = staticCompositionLocalOf { true }

/** When on, photography is desaturated so artwork joins the monochrome system. */
val LocalGrayscaleArtwork = staticCompositionLocalOf { false }

/**
 * How much of the bottom of the screen the floating chrome — the strip and the navigation pill —
 * is currently covering.
 *
 * Anything that draws at the bottom of a screen rather than inside its scrolling content needs this
 * to clear the chrome. The shell owns the number because the shell is what decides whether either
 * piece is on screen.
 */
val LocalChromeInset = staticCompositionLocalOf { 0.dp }

/**
 * The one place a theme is assembled.
 *
 * A theme is four things — colours, type, shapes and decor — and they are chosen together here so
 * that no screen ever has to ask which theme is running. Adding a third theme means adding a branch
 * in this function and a set of tokens; it does not mean touching a component.
 *
 * Theme is presentation only. Nothing on this path reaches playback, the queue, downloads,
 * favourites, the listening log or the media session.
 */
@Composable
fun HakaiTheme(
    style: HakaiThemeStyle = HakaiThemeStyle.AURORA,
    themeMode: ThemeMode = ThemeMode.DARK,
    grayscaleArtwork: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    val colors = when {
        style == HakaiThemeStyle.AURORA && dark -> AuroraDarkColors
        style == HakaiThemeStyle.AURORA -> AuroraLightColors
        dark -> MonochromeDarkColors
        else -> MonochromeLightColors
    }

    val decor = when (style) {
        HakaiThemeStyle.AURORA -> HakaiDecor(
            heroHeader = true,
            circularPlayerArtwork = true,
            wordmark = AuroraWordmark,
        )

        HakaiThemeStyle.MONOCHROME -> HakaiDecor(
            heroHeader = false,
            circularPlayerArtwork = false,
            wordmark = MonochromeWordmark,
        )
    }

    CompositionLocalProvider(
        LocalHakaiSpacing provides HakaiSpacing(),
        LocalIsDarkTheme provides dark,
        LocalGrayscaleArtwork provides grayscaleArtwork,
        LocalHakaiColors provides colors,
        LocalHakaiDecor provides decor,
    ) {
        MaterialTheme(
            colorScheme = colors.toMaterialScheme(dark),
            typography = when (style) {
                HakaiThemeStyle.AURORA -> AuroraTypography
                HakaiThemeStyle.MONOCHROME -> MonochromeTypography
            },
            shapes = when (style) {
                HakaiThemeStyle.AURORA -> AuroraShapes
                HakaiThemeStyle.MONOCHROME -> MonochromeShapes
            },
            content = content,
        )
    }
}

object HakaiTheme {
    val spacing: HakaiSpacing
        @Composable @ReadOnlyComposable get() = LocalHakaiSpacing.current

    val isDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalIsDarkTheme.current

    val grayscaleArtwork: Boolean
        @Composable @ReadOnlyComposable get() = LocalGrayscaleArtwork.current

    val chromeInset: Dp
        @Composable @ReadOnlyComposable get() = LocalChromeInset.current

    val colors: HakaiColors
        @Composable @ReadOnlyComposable get() = LocalHakaiColors.current

    val decor: HakaiDecor
        @Composable @ReadOnlyComposable get() = LocalHakaiDecor.current
}
