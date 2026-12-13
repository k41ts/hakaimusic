package com.hakai.music.presentation.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Stage: the web app's palette (web/DESIGN.md). One black ground; surfaces rise by lightness alone
 * (#000, #111, #1a1a1a, #2a2a2a). Primary actions are inverted, white with black on it. The hue is
 * not here: it is the playing song's, read from its cover (see [LocalPlayingAccent]).
 */
internal object StagePalette {
    val Ground = Color(0xFF000000)
    val Surface = Color(0xFF111111)
    val Hover = Color(0xFF1A1A1A)
    val Raised = Color(0xFF2A2A2A)
    val Control = Color(0xFF444444)
    val Text = Color(0xFFFFFFFF)
    val Muted = Color(0xFFB4B4B4)
    val Faint = Color(0xFF949494)

    /** The phone app's lime: the playing hue until a cover has been read, and for grey covers. */
    val Lime = Color(0xFFC6F24E)
}

internal val StageColors = HakaiColors(
    background = StagePalette.Ground,
    surface = StagePalette.Surface,
    elevatedSurface = StagePalette.Hover,
    textPrimary = StagePalette.Text,
    textSecondary = StagePalette.Muted,
    accent = StagePalette.Text,
    onAccent = StagePalette.Ground,
    control = StagePalette.Raised,
    onControl = StagePalette.Text,
    navigation = StagePalette.Ground,
    card = StagePalette.Surface,
    chip = StagePalette.Surface,
    onChip = StagePalette.Muted,
    border = StagePalette.Hover,
    heroGradient = listOf(StagePalette.Ground, StagePalette.Ground),
    featureGradient = listOf(StagePalette.Surface, StagePalette.Surface),
    onFeature = StagePalette.Text,
)

/**
 * The Monochrome theme is monochrome by design: hierarchy comes from contrast, weight and spacing,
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

/**
 * Aurora is the design the reference sets out: a near-black ground with a violet cast, one lime
 * accent carrying every active state, and warm gradients reserved for the two places that are meant
 * to feel like artwork — the top of Home and the featured card.
 */
internal object AuroraPalette {
    val Void = Color(0xFF08070C)
    val Surface = Color(0xFF121118)
    val Elevated = Color(0xFF1C1A24)
    val Card = Color(0xFF1A1822)
    val Navigation = Color(0xFF17151E)
    val Control = Color(0xFF241F2E)
    val Border = Color(0xFF2A2635)
    val Muted = Color(0xFFA8A4B4)
    val White = Color(0xFFFFFFFF)
    val Lime = Color(0xFFC6F24E)
    val OnLime = Color(0xFF11160A)

    val HeroPink = Color(0xFFE0559B)
    val HeroViolet = Color(0xFF7B45D6)
    val FeatureLilac = Color(0xFFDCA9F7)
    val FeatureViolet = Color(0xFFAE6BE8)
    val OnFeature = Color(0xFF1B0A26)

    val HeroPinkTint = Color(0xFFF9CBE0)
    val HeroVioletTint = Color(0xFFD6C2F5)

    val PaperVoid = Color(0xFFF6F4FA)
    val PaperSurface = Color(0xFFFFFFFF)
    val PaperElevated = Color(0xFFEFEBF7)
    val PaperBorder = Color(0xFFE2DEEC)
    val PaperMuted = Color(0xFF5C5769)
    val PaperInk = Color(0xFF14121B)
}

internal val MonochromeDarkColors = HakaiColors(
    background = HakaiPalette.Black,
    surface = HakaiPalette.Ink,
    elevatedSurface = HakaiPalette.Graphite,
    textPrimary = HakaiPalette.White,
    textSecondary = HakaiPalette.Muted,
    accent = HakaiPalette.White,
    onAccent = HakaiPalette.Black,
    control = HakaiPalette.Graphite,
    onControl = HakaiPalette.White,
    navigation = HakaiPalette.Graphite,
    card = HakaiPalette.Charcoal,
    chip = HakaiPalette.Charcoal,
    onChip = HakaiPalette.Muted,
    border = HakaiPalette.Border,
    heroGradient = listOf(HakaiPalette.Black, HakaiPalette.Black),
    featureGradient = listOf(HakaiPalette.Charcoal, HakaiPalette.Charcoal),
    onFeature = HakaiPalette.White,
)

internal val MonochromeLightColors = HakaiColors(
    background = HakaiPalette.Paper,
    surface = HakaiPalette.White,
    elevatedSurface = HakaiPalette.PaperSurface,
    textPrimary = HakaiPalette.Black,
    textSecondary = HakaiPalette.PaperMuted,
    accent = HakaiPalette.Black,
    onAccent = HakaiPalette.White,
    control = HakaiPalette.PaperSurface,
    onControl = HakaiPalette.Black,
    navigation = HakaiPalette.PaperSurface,
    card = HakaiPalette.PaperSurface,
    chip = HakaiPalette.PaperSurface,
    onChip = HakaiPalette.PaperMuted,
    border = HakaiPalette.PaperBorder,
    heroGradient = listOf(HakaiPalette.Paper, HakaiPalette.Paper),
    featureGradient = listOf(HakaiPalette.PaperSurface, HakaiPalette.PaperSurface),
    onFeature = HakaiPalette.Black,
)

internal val AuroraDarkColors = HakaiColors(
    background = AuroraPalette.Void,
    surface = AuroraPalette.Surface,
    elevatedSurface = AuroraPalette.Elevated,
    textPrimary = AuroraPalette.White,
    textSecondary = AuroraPalette.Muted,
    accent = AuroraPalette.Lime,
    onAccent = AuroraPalette.OnLime,
    control = AuroraPalette.Control,
    onControl = AuroraPalette.White,
    navigation = AuroraPalette.Navigation,
    card = AuroraPalette.Card,
    chip = AuroraPalette.Control,
    onChip = AuroraPalette.Muted,
    border = AuroraPalette.Border,
    heroGradient = listOf(AuroraPalette.HeroPink, AuroraPalette.HeroViolet, AuroraPalette.Void),
    featureGradient = listOf(AuroraPalette.FeatureLilac, AuroraPalette.FeatureViolet),
    onFeature = AuroraPalette.OnFeature,
)

internal val AuroraLightColors = HakaiColors(
    background = AuroraPalette.PaperVoid,
    surface = AuroraPalette.PaperSurface,
    elevatedSurface = AuroraPalette.PaperElevated,
    textPrimary = AuroraPalette.PaperInk,
    textSecondary = AuroraPalette.PaperMuted,
    accent = AuroraPalette.Lime,
    onAccent = AuroraPalette.OnLime,
    control = AuroraPalette.PaperElevated,
    onControl = AuroraPalette.PaperInk,
    navigation = AuroraPalette.PaperSurface,
    card = AuroraPalette.PaperSurface,
    chip = AuroraPalette.PaperElevated,
    onChip = AuroraPalette.PaperMuted,
    border = AuroraPalette.PaperBorder,
    // Tinted rather than saturated: the light scheme sets near-black text on this wash, and the
    // dark theme's pink and violet do not leave it readable.
    heroGradient = listOf(
        AuroraPalette.HeroPinkTint,
        AuroraPalette.HeroVioletTint,
        AuroraPalette.PaperVoid,
    ),
    featureGradient = listOf(AuroraPalette.FeatureLilac, AuroraPalette.FeatureViolet),
    onFeature = AuroraPalette.OnFeature,
)

/**
 * Material's own scheme, derived from the tokens.
 *
 * Every component in the app already speaks Material, so deriving the scheme rather than replacing
 * it is what lets one theme switch repaint the whole interface without a component being rewritten.
 */
internal fun HakaiColors.toMaterialScheme(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = elevatedSurface,
        onPrimaryContainer = textPrimary,
        secondary = textPrimary,
        onSecondary = background,
        secondaryContainer = elevatedSurface,
        onSecondaryContainer = textPrimary,
        tertiary = textSecondary,
        onTertiary = background,
        background = background,
        onBackground = textPrimary,
        surface = surface,
        onSurface = textPrimary,
        surfaceVariant = chip,
        onSurfaceVariant = textSecondary,
        surfaceContainer = card,
        surfaceContainerHigh = navigation,
        outline = border,
        outlineVariant = elevatedSurface,
        error = textPrimary,
        onError = background,
        errorContainer = elevatedSurface,
        onErrorContainer = textPrimary,
        inverseSurface = textPrimary,
        inverseOnSurface = background,
    )
}
