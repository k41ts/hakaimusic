package com.hakai.music.presentation.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

/** The themes a user can pick between in Settings. */
enum class HakaiThemeStyle(val label: String, val description: String) {

    /**
     * The current design language, taken from the visual reference: near-black ground, one lime
     * accent, rounded cards and a floating navigation pill.
     */
    AURORA(
        label = "Aurora",
        description = "Deep dark surfaces, a single lime accent and rounded cards.",
    ),

    /** The interface HakaiMusic shipped with: no hue at all, hierarchy from contrast and weight. */
    MONOCHROME(
        label = "Monochrome",
        description = "The original black-and-white interface.",
    ),
}

/**
 * The semantic colour vocabulary every screen is written against.
 *
 * Components ask for *what a colour is for* — a card, a chip, a control, secondary text — and the
 * theme decides what that means. Adding a theme is therefore a matter of supplying one more set of
 * these values; no component has to know a theme exists.
 */
@Immutable
data class HakaiColors(
    val background: Color,
    val surface: Color,
    val elevatedSurface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val onAccent: Color,
    val control: Color,
    val onControl: Color,
    val navigation: Color,
    val card: Color,
    val chip: Color,
    val onChip: Color,
    val border: Color,
    /** Behind the top of Home. A single-colour list is a flat header, which is a valid theme. */
    val heroGradient: List<Color>,
    /** The featured card in Curated. [onFeature] is the text that has to survive on top of it. */
    val featureGradient: List<Color>,
    val onFeature: Color,
)

/**
 * Presentation choices that are not colours: the shape language a theme applies to things that
 * cannot be expressed as a corner radius alone.
 */
@Immutable
data class HakaiDecor(
    /** Whether Home paints [HakaiColors.heroGradient] behind its header. */
    val heroHeader: Boolean,
    /** Whether the full player shows a circular cover, as the Aurora reference does. */
    val circularPlayerArtwork: Boolean,
    /**
     * How the HAKAI wordmark is set.
     *
     * A theme's display face is not automatically its brand mark. Monochrome's pixel face *is* the
     * wordmark — it is the whole point of that theme. Aurora is soft, rounded and photographic, and
     * a bitmap face reads as an artefact against it, so there it becomes wide-tracked caps: the
     * plainest treatment that still reads as a mark rather than a heading.
     */
    val wordmark: TextStyle,
)

val LocalHakaiColors = staticCompositionLocalOf { AuroraDarkColors }

val LocalHakaiDecor = staticCompositionLocalOf {
    HakaiDecor(heroHeader = true, circularPlayerArtwork = true, wordmark = AuroraWordmark)
}
