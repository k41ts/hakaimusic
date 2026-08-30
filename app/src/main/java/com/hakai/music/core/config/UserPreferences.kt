package com.hakai.music.core.config

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hakai.music.presentation.theme.ThemeMode
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.preferencesStore: DataStore<Preferences> by preferencesDataStore(name = "hakai_prefs")

data class UserSettings(
    val themeMode: ThemeMode,
    val grayscaleArtwork: Boolean,
    val downloadTreeUri: String?,
    val preferHighQualityAudio: Boolean,
)

@Singleton
class UserPreferences @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {

    val settings: Flow<UserSettings> = context.preferencesStore.data.map { prefs ->
        UserSettings(
            themeMode = prefs[KEY_THEME_MODE]
                ?.let { stored -> ThemeMode.entries.firstOrNull { it.name == stored } }
                ?: ThemeMode.DARK,
            grayscaleArtwork = prefs[KEY_GRAYSCALE_ARTWORK] ?: true,
            downloadTreeUri = prefs[KEY_DOWNLOAD_TREE_URI],
            preferHighQualityAudio = prefs[KEY_HIGH_QUALITY_AUDIO] ?: true,
        )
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

    private companion object {
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_GRAYSCALE_ARTWORK = booleanPreferencesKey("grayscale_artwork")
        val KEY_DOWNLOAD_TREE_URI = stringPreferencesKey("download_tree_uri")
        val KEY_HIGH_QUALITY_AUDIO = booleanPreferencesKey("high_quality_audio")
    }
}
