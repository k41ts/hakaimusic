package com.hakai.music.core.config

import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.data.local.dao.SettingDao
import com.hakai.music.data.local.entity.SettingEntity
import com.hakai.music.di.IoDispatcher
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Configuration lives outside the code and survives a cold offline start.
 *
 * Resolution order is: cached config, then the baked-in default. A remote fetch only ever *replaces*
 * the cache after it validates, so a bad payload leaves the app on its last known-good settings.
 */
@Singleton
class ConfigProvider @Inject constructor(
    private val settingDao: SettingDao,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {

    private val _config = MutableStateFlow(AppConfig.DEFAULT)
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    suspend fun loadCached() = withContext(ioDispatcher) {
        val cached = settingDao.get(KEY_CONFIG)
            ?.let { runCatching { json.decodeFromString<AppConfig>(it) }.getOrNull() }
            ?.takeIf { it.isValid() }
        if (cached != null) _config.value = cached
    }

    /**
     * @return true when a newer, valid config replaced the current one.
     */
    suspend fun refresh(url: String): Boolean = withContext(ioDispatcher) {
        if (!url.startsWith("https://")) return@withContext false
        val body = runCatching {
            okHttpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) null else response.body.string()
            }
        }.getOrNull() ?: return@withContext false

        val remote = runCatching { json.decodeFromString<AppConfig>(body) }.getOrNull()
        if (remote == null || !remote.isValid()) {
            HakaiLog.warn(LogArea.CONFIG, "remote config rejected")
            return@withContext false
        }
        if (remote.version <= _config.value.version) return@withContext false

        settingDao.put(SettingEntity(KEY_CONFIG, json.encodeToString(AppConfig.serializer(), remote)))
        _config.value = remote
        HakaiLog.info(LogArea.CONFIG) { "config updated to version ${remote.version}" }
        true
    }

    /**
     * Fetches a remote bridge script and returns it only when its SHA-256 matches the hash declared
     * in config. An unverified script is never handed to the WebView.
     */
    suspend fun fetchVerifiedBridgeScript(): String? = withContext(ioDispatcher) {
        val current = _config.value
        val url = current.bridgeScriptUrl ?: return@withContext null
        val expected = current.bridgeScriptSha256?.lowercase() ?: return@withContext null

        val script = runCatching {
            okHttpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) null else response.body.string()
            }
        }.getOrNull() ?: return@withContext null

        val actual = sha256(script)
        if (actual != expected) {
            HakaiLog.warn(LogArea.CONFIG, "bridge script hash mismatch; script discarded")
            return@withContext null
        }
        script
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray())
            .joinToString("") { byte -> "%02x".format(byte) }

    private companion object {
        const val KEY_CONFIG = "app_config"
    }
}
