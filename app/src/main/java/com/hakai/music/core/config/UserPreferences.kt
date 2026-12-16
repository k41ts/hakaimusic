package com.hakai.music.core.config

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hakai.music.domain.model.UpNextMode
import com.hakai.music.presentation.theme.HakaiThemeStyle
import com.hakai.music.presentation.theme.ThemeMode
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.preferencesStore: DataStore<Preferences> by preferencesDataStore(name = "hakai_prefs")

data class UserSettings(
    val themeStyle: HakaiThemeStyle,
    val themeMode: ThemeMode,
    val grayscaleArtwork: Boolean,
    val downloadTreeUri: String?,
    val preferHighQualityAudio: Boolean,
    val normalizeLoudness: Boolean,
    val lyricsEnabled: Boolean,
    val romanizeLyrics: Boolean,
) {
    companion object {
        /**
         * What a screen shows before the store has been read. It must match the fallbacks in
         * [UserPreferences.settings] — two copies of these defaults drifting apart is a flicker on
         * every cold start.
         */
        val DEFAULT = UserSettings(
            themeStyle = HakaiThemeStyle.STAGE,
            themeMode = ThemeMode.DARK,
            grayscaleArtwork = false,
            downloadTreeUri = null,
            preferHighQualityAudio = true,
            normalizeLoudness = true,
            lyricsEnabled = true,
            romanizeLyrics = true,
        )
    }
}

@Singleton
class UserPreferences @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {

    val settings: Flow<UserSettings> = context.preferencesStore.data.map { prefs ->
        val style = prefs[KEY_THEME_STYLE]
            ?.let { stored -> HakaiThemeStyle.entries.firstOrNull { it.name == stored } }
            ?: HakaiThemeStyle.STAGE
        UserSettings(
            themeStyle = style,
            themeMode = prefs[KEY_THEME_MODE]
                ?.let { stored -> ThemeMode.entries.firstOrNull { it.name == stored } }
                ?: ThemeMode.DARK,
            // Until the user says otherwise, artwork follows the theme: Monochrome desaturates it
            // so photography joins the system, Aurora leaves it alone. Once toggled, the choice
            // is theirs and survives a theme switch.
            grayscaleArtwork = prefs[KEY_GRAYSCALE_ARTWORK]
                ?: (style == HakaiThemeStyle.MONOCHROME),
            downloadTreeUri = prefs[KEY_DOWNLOAD_TREE_URI],
            preferHighQualityAudio = prefs[KEY_HIGH_QUALITY_AUDIO] ?: true,
            normalizeLoudness = prefs[KEY_NORMALIZE_LOUDNESS] ?: true,
            lyricsEnabled = prefs[KEY_LYRICS_ENABLED] ?: true,
            romanizeLyrics = prefs[KEY_ROMANIZE_LYRICS] ?: true,
        )
    }

    /** What Up next fills itself with; similar songs until the listener picks otherwise. */
    val upNextMode: Flow<UpNextMode> = context.preferencesStore.data.map { prefs ->
        prefs[KEY_UP_NEXT_MODE]?.let { stored -> UpNextMode.entries.firstOrNull { it.name == stored } }
            ?: UpNextMode.SIMILAR
    }

    suspend fun setUpNextMode(mode: UpNextMode) {
        context.preferencesStore.edit { it[KEY_UP_NEXT_MODE] = mode.name }
    }

    suspend fun setThemeStyle(style: HakaiThemeStyle) {
        context.preferencesStore.edit { it[KEY_THEME_STYLE] = style.name }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.preferencesStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setGrayscaleArtwork(enabled: Boolean) {
        context.preferencesStore.edit { it[KEY_GRAYSCALE_ARTWORK] = enabled }
    }

    suspend fun setDownloadTreeUri(uri: String?) {
        context.preferencesStore.edit { prefs ->
            if (uri == null) prefs.remove(KEY_DOWNLOAD_TREE_URI) else prefs[KEY_DOWNLOAD_TREE_URI] = uri
        }
    }

    suspend fun setPreferHighQualityAudio(enabled: Boolean) {
        context.preferencesStore.edit { it[KEY_HIGH_QUALITY_AUDIO] = enabled }
    }

    suspend fun setNormalizeLoudness(enabled: Boolean) {
        context.preferencesStore.edit { it[KEY_NORMALIZE_LOUDNESS] = enabled }
    }

    suspend fun setLyricsEnabled(enabled: Boolean) {
        context.preferencesStore.edit { it[KEY_LYRICS_ENABLED] = enabled }
    }

    suspend fun setRomanizeLyrics(enabled: Boolean) {
        context.preferencesStore.edit { it[KEY_ROMANIZE_LYRICS] = enabled }
    }

    private companion object {
        val KEY_THEME_STYLE = stringPreferencesKey("theme_style")
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_GRAYSCALE_ARTWORK = booleanPreferencesKey("grayscale_artwork")
        val KEY_DOWNLOAD_TREE_URI = stringPreferencesKey("download_tree_uri")
        val KEY_HIGH_QUALITY_AUDIO = booleanPreferencesKey("high_quality_audio")
        val KEY_NORMALIZE_LOUDNESS = booleanPreferencesKey("normalize_loudness")
        val KEY_LYRICS_ENABLED = booleanPreferencesKey("lyrics_enabled")
        val KEY_ROMANIZE_LYRICS = booleanPreferencesKey("romanize_lyrics")
        val KEY_UP_NEXT_MODE = stringPreferencesKey("up_next_mode")
    }
}
