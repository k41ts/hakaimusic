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
val LocalGrayscaleArtwork = staticCompositionLocalOf { true }

@Composable
fun HakaiTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    grayscaleArtwork: Boolean = true,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    CompositionLocalProvider(
        LocalHakaiSpacing provides HakaiSpacing(),
        LocalIsDarkTheme provides dark,
        LocalGrayscaleArtwork provides grayscaleArtwork,
    ) {
        MaterialTheme(
            colorScheme = if (dark) HakaiDarkColors else HakaiLightColors,
            typography = HakaiTypography,
            shapes = HakaiShapes,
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
}
