package com.hakai.music.presentation.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hakai.music.BuildConfig
import com.hakai.music.presentation.components.FilterChipRow
import com.hakai.music.presentation.components.SectionHeader
import com.hakai.music.presentation.theme.HakaiTheme
import com.hakai.music.presentation.theme.HakaiThemeStyle
import com.hakai.music.presentation.theme.ThemeMode

@Composable
fun SettingsScreen(
    contentPadding: PaddingValues,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.lg),
    ) {
        Text(
            // Stage sets page titles in sentence case, as the web app does.
            text = if (HakaiTheme.decor.stage) "Settings" else "SETTINGS",
            style = if (HakaiTheme.decor.stage) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displayMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )

        AccountSection()

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        SectionHeader(title = "Appearance")

        Text(
            text = "Theme",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )

        FilterChipRow(
            options = HakaiThemeStyle.entries,
            selected = settings.themeStyle,
            label = { it.label },
            onSelect = viewModel::setThemeStyle,
            contentPadding = PaddingValues(horizontal = 0.dp),
        )

        Text(
            text = settings.themeStyle.description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Stage is black by design, so brightness has nothing to change there.
        if (settings.themeStyle != HakaiThemeStyle.STAGE) {
            Text(
                text = "Brightness",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            FilterChipRow(
                options = ThemeMode.entries,
                selected = settings.themeMode,
                label = { it.name.lowercase().replaceFirstChar(Char::uppercase) },
                onSelect = viewModel::setThemeMode,
                contentPadding = PaddingValues(horizontal = 0.dp),
            )
        }

        SettingSwitch(
            title = "Monochrome artwork",
            description = "Desaturate cover art so it matches the rest of the interface.",
            checked = settings.grayscaleArtwork,
            onCheckedChange = viewModel::setGrayscaleArtwork,
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        SectionHeader(title = "Playback")

        SettingSwitch(
            title = "Prefer high quality audio",
            description = "Pick the highest available audio bitrate. Uses more data.",
            checked = settings.preferHighQualityAudio,
            onCheckedChange = viewModel::setPreferHighQualityAudio,
        )

        SettingSwitch(
            title = "Match volume between tracks",
            description = "Use the loudness YouTube measured for each upload so one track is not " +
                "suddenly louder than the last.",
            checked = settings.normalizeLoudness,
            onCheckedChange = viewModel::setNormalizeLoudness,
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        SectionHeader(title = "Lyrics")

        SettingSwitch(
            title = "Show lyrics",
            description = "Look up synced lyrics for the track that is playing.",
            checked = settings.lyricsEnabled,
            onCheckedChange = viewModel::setLyricsEnabled,
        )

        SettingSwitch(
            title = "Romanise lyrics",
            description = "Show a Latin-script reading under lines in other writing systems. " +
                "Kanji is left alone — its reading cannot be derived without a dictionary.",
            checked = settings.romanizeLyrics,
            onCheckedChange = viewModel::setRomanizeLyrics,
        )

        if (BuildConfig.DEBUG) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            RecommendationDebugSection()
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        SectionHeader(title = "Privacy")

        Text(
            text = "HakaiMusic collects nothing. No analytics, no advertising id, no profiling. " +
                "Your library, history and queue never leave this device.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = HakaiTheme.spacing.minTouchTarget)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HakaiTheme.spacing.md),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
