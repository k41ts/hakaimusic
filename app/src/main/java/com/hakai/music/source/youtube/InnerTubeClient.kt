package com.hakai.music.source.youtube

import com.hakai.music.core.error.AppError
import com.hakai.music.core.error.AppException
import com.hakai.music.core.error.appErrorForHttpStatus
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.di.IoDispatcher
import java.io.IOException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Minimal InnerTube transport. Discovery speaks as the WEB client; streaming speaks as ANDROID_VR.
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

    private data class ClientConfig(
        val apiKey: String,
        val clientVersion: String,
        /**
         * The anonymous visitor identity the live page is currently handing out.
         *
         * Not decoration. Without it the streaming identities are answered with
         * `LOGIN_REQUIRED / "Sign in to confirm you're not a bot"`, and the URLs that do come back
         * serve only an opening slice of the file before refusing the rest.
         */
        val visitorData: String?,
        /** When this config stops being trusted; a failed scrape's fallback is retried sooner. */
        val expiresAtMillis: Long,
    )

    private val configLock = Mutex()
    @Volatile private var cachedConfig: ClientConfig? = null

    /**
     * Forgets the scraped config, so the next call scrapes a fresh visitor id.
     *
     * A visitor id can go bad while the app lives: every stream minted under it is then served
     * only for its opening megabyte or so and refused past that, while a fresh id from the same
     * connection gets whole files again. Measured on the web server 2026-12-16.
     */
    fun resetClientConfig() {
        cachedConfig = null
    }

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

    /**
     * The same API as YouTube Music speaks it (WEB_REMIX), for song search and song radio.
     *
     * A separate identity on a separate host: it needs no API key, and the version and visitor id
     * scraped from www.youtube.com are not sent, because they belong to the WEB client.
     */
    suspend fun music(endpoint: String, body: JsonObject): JsonObject = withContext(ioDispatcher) {
        val payload = buildJsonObject {
            put(
                "context",
                buildJsonObject {
                    put(
                        "client",
                        buildJsonObject {
                            put("clientName", MUSIC_CLIENT_NAME)
                            put("clientVersion", MUSIC_CLIENT_VERSION)
                            put("hl", "en")
                            put("gl", "ID")
                        },
                    )
                },
            )
            body.forEach { (key, value) -> put(key, value) }
        }
        val request = Request.Builder()
            .url("$MUSIC_BASE_URL/$endpoint?prettyPrint=false")
            .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody(JSON_MEDIA_TYPE))
            .header("X-Youtube-Client-Name", MUSIC_CLIENT_NAME_ID)
            .header("X-Youtube-Client-Version", MUSIC_CLIENT_VERSION)
            .header("Origin", MUSIC_ORIGIN)
            .header("Referer", "$MUSIC_ORIGIN/")
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/json")
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            appErrorForHttpStatus(response.code)?.let { throw AppException(it) }
            runCatching { json.parseToJsonElement(response.body.string()) as JsonObject }
                .getOrElse { throw AppException(AppError.ResolverBroken) }
        }
    }

    /**
     * Player response for streaming, asked for as one of the [StreamingClient] identities.
     *
     * The WEB client answers with `signatureCipher` on every format and no `url`, which leaves
     * nothing for ExoPlayer to open and nothing for a download to write. The clients here answer
     * with plain `url` fields, so one response serves both pipelines without a cipher
     * implementation that would go stale on YouTube's schedule.
     *
     * Which identity works is not stable: ANDROID_VR is now regularly refused with "Sign in to
     * confirm you're not a bot", and IOS answers the same videos with plain urls. The caller walks
     * the list rather than trusting any single one.
     */
    suspend fun playerForStreaming(videoId: String, client: StreamingClient): JsonObject =
        post(
            endpoint = "player",
            continuation = null,
            body = buildJsonObject {
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            },
            client = client.transport(),
            // A player call answers in well under a second when the network is healthy. Waiting the
            // shared client's 45 s on each of three identities is what turned a weak signal into a
            // spinner that never said anything.
            timeoutSeconds = STREAMING_TIMEOUT_S,
        )

    /**
     * Search suggestions, from YouTube's own autocomplete service.
     *
     * This is a different host from InnerTube and answers a bare JSON array rather than a renderer
     * tree: `["panic at", ["panic at the disco", ...], ...]`. It needs no key and no client
     * identity, so it stays a plain GET instead of going through [post].
     */
    suspend fun suggestions(query: String): List<String> = withContext(ioDispatcher) {
        val url = "$SUGGEST_URL?client=firefox&ds=yt&hl=en&q=" + URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw AppException(AppError.ResolverBroken)
            val text = response.body.string()
            val parsed = runCatching { json.parseToJsonElement(text).jsonArray }.getOrElse {
                HakaiLog.warn(LogArea.SEARCH, "unparseable suggestion response")
                throw AppException(AppError.ResolverBroken)
            }
            parsed.getOrNull(1)?.jsonArray.orEmpty().mapNotNull {
                (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
            }
        }
    }

    private fun StreamingClient.transport(): Client = when (this) {
        StreamingClient.VISIONOS -> Client.VISIONOS
        StreamingClient.ANDROID_VR -> Client.ANDROID_VR
        StreamingClient.IOS -> Client.IOS
    }

    private suspend fun post(
        endpoint: String,
        continuation: String?,
        body: JsonObject,
        client: Client = Client.WEB,
        timeoutSeconds: Long? = null,
    ): JsonObject = withContext(ioDispatcher) {
        val config = clientConfig()
        // Only the WEB identity has a scraped version to track. The VR one is pinned on purpose:
        // its usefulness here is tied to a version that still answers with plain urls.
        val clientVersion = when (client) {
            Client.WEB -> config.clientVersion
            Client.VISIONOS -> VISIONOS_CLIENT_VERSION
            Client.ANDROID_VR -> ANDROID_VR_CLIENT_VERSION
            Client.IOS -> IOS_CLIENT_VERSION
        }
        val payload = buildJsonObject {
            put("context", context(client, clientVersion, config.visitorData))
            body.forEach { (key, value) -> put(key, value) }
            if (continuation != null) put("continuation", continuation)
        }

        val request = Request.Builder()
            .url("$BASE_URL/$endpoint?prettyPrint=false")
            .post(json.encodeToString(JsonObject.serializer(), payload).toRequestBody(JSON_MEDIA_TYPE))
            .header("X-Goog-Api-Key", config.apiKey)
            .header("X-Youtube-Client-Name", client.nameId)
            .header("X-Youtube-Client-Version", clientVersion)
            .header("Origin", ORIGIN)
            .header("User-Agent", client.userAgent)
            .header("Content-Type", "application/json")
            .apply { config.visitorData?.let { header("X-Goog-Visitor-Id", it) } }
            .build()

        val call = okHttpClient.newCall(request)
        timeoutSeconds?.let { call.timeout().timeout(it, TimeUnit.SECONDS) }
        call.execute().use { response ->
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

    private fun context(
        client: Client,
        clientVersion: String,
        visitorData: String?,
    ): JsonObject = buildJsonObject {
        put(
            "client",
            buildJsonObject {
                put("clientName", client.clientName)
                put("clientVersion", clientVersion)
                put("hl", "en")
                put("gl", "US")
                visitorData?.let { put("visitorData", it) }
                when (client) {
                    Client.WEB -> put("platform", "DESKTOP")
                    // The headset identity, described the way a real one describes itself.
                    Client.VISIONOS -> {
                        put("deviceMake", VISIONOS_DEVICE_MAKE)
                        put("deviceModel", VISIONOS_DEVICE_MODEL)
                        put("osName", VISIONOS_OS_NAME)
                        put("osVersion", VISIONOS_OS_VERSION)
                    }
                    // The VR client is answered with 400 unless it also describes the headset it
                    // ships on, so these fields are part of the identity, not decoration.
                    Client.ANDROID_VR -> {
                        put("androidSdkVersion", ANDROID_VR_SDK_VERSION)
                        put("deviceMake", ANDROID_VR_DEVICE_MAKE)
                        put("deviceModel", ANDROID_VR_DEVICE_MODEL)
                        put("osName", "Android")
                        put("osVersion", ANDROID_VR_OS_VERSION)
                    }
                    // The iOS identity is likewise only answered when it describes a real handset.
                    Client.IOS -> {
                        put("deviceMake", IOS_DEVICE_MAKE)
                        put("deviceModel", IOS_DEVICE_MODEL)
                        put("osName", IOS_OS_NAME)
                        put("osVersion", IOS_OS_VERSION)
                    }
                }
            },
        )
    }

    private enum class Client(val clientName: String, val nameId: String, val userAgent: String) {
        WEB(WEB_CLIENT_NAME, WEB_CLIENT_NAME_ID, USER_AGENT),
        VISIONOS(VISIONOS_CLIENT_NAME, VISIONOS_CLIENT_NAME_ID, VISIONOS_USER_AGENT),
        ANDROID_VR(ANDROID_VR_CLIENT_NAME, ANDROID_VR_CLIENT_NAME_ID, ANDROID_VR_USER_AGENT),
        IOS(IOS_CLIENT_NAME, IOS_CLIENT_NAME_ID, IOS_USER_AGENT),
    }

    /**
     * The streaming identities [playerForStreaming] will speak as, in the order worth trying.
     *
     * [userAgent] is part of the result, not an implementation detail: a stream URL is minted for
     * the client that asked for it and is answered with 403 when it is later fetched as anything
     * else. Whoever opens the URL has to send this back.
     */
    enum class StreamingClient(val userAgent: String) {
        /**
         * First because it is the only identity here whose URLs serve the whole file.
         *
         * The others need a GVS PO token, which this app cannot mint; without one their URLs are
         * answered for an opening slice (about a megabyte) and then refused. That is a song that
         * stops a minute in, so [DirectStreamResolver] checks the end of a URL before using it.
         */
        VISIONOS(VISIONOS_USER_AGENT),
        ANDROID_VR(ANDROID_VR_USER_AGENT),
        IOS(IOS_USER_AGENT),
    }

    private suspend fun clientConfig(): ClientConfig = configLock.withLock {
        cachedConfig?.takeIf { it.expiresAtMillis > System.currentTimeMillis() }?.let { return it }
        val scraped = runCatching { scrapeConfig() }
            .onFailure { HakaiLog.warn(LogArea.SEARCH, "client config scrape failed", it) }
            .getOrNull()
        val config = scraped
            ?: ClientConfig(FALLBACK_API_KEY, FALLBACK_CLIENT_VERSION, null, System.currentTimeMillis() + FAILED_CONFIG_TTL_MS)
        cachedConfig = config
        config
    }

    /**
     * The visitor id as it appears in the page, unescaped.
     *
     * It is embedded in a JSON string literal, so it arrives with `=` style escapes that the
     * server rejects if replayed verbatim. Decoding it as the JSON string it is beats hand-rolling
     * the escape rules.
     */
    private fun visitorData(html: String): String? {
        val raw = VISITOR_DATA_REGEX.find(html)?.groupValues?.get(1) ?: return null
        return runCatching {
            json.parseToJsonElement("\"" + raw + "\"").jsonPrimitive.content
        }.getOrElse {
            HakaiLog.warn(LogArea.SEARCH, "unparseable visitorData")
            null
        }
    }

    private fun scrapeConfig(): ClientConfig? {
        val request = Request.Builder()
            .url(ORIGIN)
            .header("User-Agent", USER_AGENT)
            .build()
        // On the first play's critical path, so it gets a short leash; a failure falls back to the
        // built-in key rather than holding the song.
        val call = okHttpClient.newCall(request)
        call.timeout().timeout(SCRAPE_TIMEOUT_S, TimeUnit.SECONDS)
        val html = call.execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body.string()
        }
        val apiKey = API_KEY_REGEX.find(html)?.groupValues?.get(1) ?: return null
        val clientVersion = CLIENT_VERSION_REGEX.find(html)?.groupValues?.get(1) ?: return null
        return ClientConfig(apiKey, clientVersion, visitorData(html), System.currentTimeMillis() + CONFIG_TTL_MS)
    }

    private companion object {
        /** A visitor id is not kept for the life of the process: it is what goes bad. */
        const val CONFIG_TTL_MS = 6L * 60 * 60 * 1000
        const val FAILED_CONFIG_TTL_MS = 5L * 60 * 1000
        const val STREAMING_TIMEOUT_S = 10L
        const val SCRAPE_TIMEOUT_S = 8L
        const val BASE_URL = "https://www.youtube.com/youtubei/v1"
        const val MUSIC_BASE_URL = "https://music.youtube.com/youtubei/v1"
        const val MUSIC_ORIGIN = "https://music.youtube.com"
        const val MUSIC_CLIENT_NAME = "WEB_REMIX"
        const val MUSIC_CLIENT_NAME_ID = "67"
        const val MUSIC_CLIENT_VERSION = "1.20251201.01.00"
        const val SUGGEST_URL = "https://suggestqueries.google.com/complete/search"
        const val ORIGIN = "https://www.youtube.com"
        const val WEB_CLIENT_NAME = "WEB"
        const val WEB_CLIENT_NAME_ID = "1"

        const val VISIONOS_CLIENT_NAME = "VISIONOS"
        const val VISIONOS_CLIENT_NAME_ID = "101"
        const val VISIONOS_CLIENT_VERSION = "1.02"
        const val VISIONOS_DEVICE_MAKE = "Apple"
        const val VISIONOS_DEVICE_MODEL = "RealityDevice17,1"
        const val VISIONOS_OS_NAME = "visionOS"
        const val VISIONOS_OS_VERSION = "26.5.23O471"
        const val VISIONOS_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 " +
                "(KHTML, like Gecko) Version/26.0 Safari/605.1.15"

        const val ANDROID_VR_CLIENT_NAME = "ANDROID_VR"
        const val ANDROID_VR_CLIENT_NAME_ID = "28"
        const val ANDROID_VR_CLIENT_VERSION = "1.60.19"
        const val ANDROID_VR_SDK_VERSION = 32
        const val ANDROID_VR_DEVICE_MAKE = "Oculus"
        const val ANDROID_VR_DEVICE_MODEL = "Quest 3"
        const val ANDROID_VR_OS_VERSION = "12"
        const val ANDROID_VR_USER_AGENT =
            "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12; GB) gzip"

        const val IOS_CLIENT_NAME = "IOS"
        const val IOS_CLIENT_NAME_ID = "5"
        const val IOS_CLIENT_VERSION = "20.10.4"
        const val IOS_DEVICE_MAKE = "Apple"
        const val IOS_DEVICE_MODEL = "iPhone16,2"
        const val IOS_OS_NAME = "iPhone"
        const val IOS_OS_VERSION = "18.3.2.22D82"
        const val IOS_USER_AGENT =
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36"

        /** Public web key. Used only until the live page yields a current one. */
        const val FALLBACK_API_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
        const val FALLBACK_CLIENT_VERSION = "2.20240509.00.00"

        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val API_KEY_REGEX = Regex("\"INNERTUBE_API_KEY\"\\s*:\\s*\"([^\"]+)\"")
        val CLIENT_VERSION_REGEX = Regex("\"INNERTUBE_CONTEXT_CLIENT_VERSION\"\\s*:\\s*\"([^\"]+)\"")
        val VISITOR_DATA_REGEX = Regex("\"visitorData\"\\s*:\\s*\"([^\"]+)\"")
    }
}
