package com.hakai.music.source.youtube

import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.error.appErrorForHttpStatus
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.di.IoDispatcher
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Minimal InnerTube transport for the WEB client.
 *
 * The API key and client version are scraped from a live YouTube page rather than hardcoded. The
 * reference app does the same, and for the same reason: a pinned client version goes stale and
 * starts getting refused, while a scraped one tracks whatever YouTube is currently serving.
 * A baked-in pair is kept only as the offline-start fallback.
 */
@Singleton
class InnerTubeClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {

    private data class ClientConfig(val apiKey: String, val clientVersion: String)

    private val configLock = Mutex()
    private var cachedConfig: ClientConfig? = null

    suspend fun search(query: String, continuation: String?, params: String?): JsonObject =
        post(
            endpoint = "search",
            continuation = continuation,
            body = buildJsonObject {
                put("query", query)
                if (params != null) put("params", params)
            },
        )

    suspend fun browse(browseId: String?, continuation: String?, params: String?): JsonObject =
        post(
            endpoint = "browse",
            continuation = continuation,
            body = buildJsonObject {
                if (browseId != null) put("browseId", browseId)
                if (params != null) put("params", params)
            },
        )

    suspend fun next(videoId: String?, playlistId: String?, continuation: String?): JsonObject =
        post(
            endpoint = "next",
            continuation = continuation,
            body = buildJsonObject {
                if (videoId != null) put("videoId", videoId)
                if (playlistId != null) put("playlistId", playlistId)
            },
        )

    suspend fun player(videoId: String): JsonObject =
        post(
            endpoint = "player",
            continuation = null,
            body = buildJsonObject {
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            },
        )

    private suspend fun post(
        endpoint: String,
        continuation: String?,
        body: JsonObject,
    ): JsonObject = withContext(ioDispatcher) {
        val config = clientConfig()
        val payload = buildJsonObject {
            put("context", context(config.clientVersion))
            body.forEach { (key, value) -> put(key, value) }
            if (continuation != null) put("continuation", continuation)
        }

        val request = Request.Builder()
            .url("$BASE_URL/$endpoint?prettyPrint=false")
            .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody(JSON_MEDIA_TYPE))
            .header("X-Goog-Api-Key", config.apiKey)
            .header("X-Youtube-Client-Name", WEB_CLIENT_NAME_ID)
            .header("X-Youtube-Client-Version", config.clientVersion)
            .header("Origin", ORIGIN)
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/json")
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            appErrorForHttpStatus(response.code)?.let { throw AppException(it) }
            val text = response.body.string()
            if (text.isBlank()) throw AppException(AppError.ResolverBroken)
            runCatching { json.parseToJsonElement(text) as JsonObject }
                .getOrElse {
                    HakaiLog.warn(LogArea.SEARCH, "unparseable $endpoint response")
                    throw AppException(AppError.ResolverBroken)
                }
        }
    }

    private fun context(clientVersion: String): JsonObject = buildJsonObject {
        put(
            "client",
            buildJsonObject {
                put("clientName", WEB_CLIENT_NAME)
                put("clientVersion", clientVersion)
                put("hl", "en")
                put("gl", "US")
                put("platform", "DESKTOP")
            },
        )
    }

    private suspend fun clientConfig(): ClientConfig = configLock.withLock {
        cachedConfig?.let { return it }
        val scraped = runCatching { scrapeConfig() }
            .onFailure { HakaiLog.warn(LogArea.SEARCH, "client config scrape failed", it) }
            .getOrNull()
        val config = scraped ?: ClientConfig(FALLBACK_API_KEY, FALLBACK_CLIENT_VERSION)
        cachedConfig = config
        config
    }

    private fun scrapeConfig(): ClientConfig? {
        val request = Request.Builder()
            .url(ORIGIN)
            .header("User-Agent", USER_AGENT)
            .build()
        val html = okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body.string()
        }
        val apiKey = API_KEY_REGEX.find(html)?.groupValues?.get(1) ?: return null
        val clientVersion = CLIENT_VERSION_REGEX.find(html)?.groupValues?.get(1) ?: return null
        return ClientConfig(apiKey, clientVersion)
    }

    private companion object {
        const val BASE_URL = "https://www.youtube.com/youtubei/v1"
        const val ORIGIN = "https://www.youtube.com"
        const val WEB_CLIENT_NAME = "WEB"
        const val WEB_CLIENT_NAME_ID = "1"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36"

        /** Public web key. Used only until the live page yields a current one. */
        const val FALLBACK_API_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
        const val FALLBACK_CLIENT_VERSION = "2.20240509.00.00"

        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val API_KEY_REGEX = Regex("\"INNERTUBE_API_KEY\"\\s*:\\s*\"([^\"]+)\"")
        val CLIENT_VERSION_REGEX = Regex("\"INNERTUBE_CONTEXT_CLIENT_VERSION\"\\s*:\\s*\"([^\"]+)\"")
    }
}
