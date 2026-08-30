package com.hakai.music.core.util

/** A validated deep link. Nothing outside this file turns raw input into one of these. */
sealed interface DeepLink {
    data class Track(val videoId: String, val startSeconds: Long?) : DeepLink
    data class Playlist(val playlistId: String) : DeepLink
    data class Channel(val channelId: String) : DeepLink
    data class Search(val query: String) : DeepLink
}

/**
 * Parses share links into a [DeepLink].
 *
 * Every field is validated against the shape YouTube actually uses before it leaves this parser, so
 * no caller ever hands unvalidated text to a WebView, the filesystem, or a network request.
 */
object DeepLinkParser {

    private val ALLOWED_HOSTS = setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "music.youtube.com",
        "youtu.be",
        "www.youtu.be",
    )

    private const val APP_SCHEME = "hakaimusic"
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val PLAYLIST_ID = Regex("^[A-Za-z0-9_-]{2,50}$")
    private val CHANNEL_ID = Regex("^(UC[A-Za-z0-9_-]{22}|@[A-Za-z0-9._-]{3,30})$")

    fun parse(raw: String): DeepLink? {
        val uri = runCatching { java.net.URI(raw.trim()) }.getOrNull() ?: return null
        return when (uri.scheme?.lowercase()) {
            APP_SCHEME -> parseAppLink(uri)
            "http", "https" -> parseWebLink(uri)
            else -> null
        }
    }

    private fun parseAppLink(uri: java.net.URI): DeepLink? {
        val query = queryParams(uri.rawQuery)
        return when (uri.host?.lowercase() ?: uri.schemeSpecificPart.trimStart('/').substringBefore('/')) {
            "track" -> query["id"]?.takeIf(VIDEO_ID::matches)
                ?.let { DeepLink.Track(it, query["t"]?.toTimeSeconds()) }

            "playlist" -> query["id"]?.takeIf(PLAYLIST_ID::matches)?.let(DeepLink::Playlist)
            "channel" -> query["id"]?.takeIf(CHANNEL_ID::matches)?.let(DeepLink::Channel)
            "search" -> query["q"]?.takeIf { it.isNotBlank() }?.let { DeepLink.Search(it) }
            else -> null
        }
    }

    private fun parseWebLink(uri: java.net.URI): DeepLink? {
        val host = uri.host?.lowercase() ?: return null
        if (host !in ALLOWED_HOSTS) return null

        val query = queryParams(uri.rawQuery)
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        val start = query["t"]?.toTimeSeconds()

        // youtu.be/<id>
        if (host.endsWith("youtu.be")) {
            return segments.firstOrNull()?.takeIf(VIDEO_ID::matches)?.let { DeepLink.Track(it, start) }
        }

        query["v"]?.takeIf(VIDEO_ID::matches)?.let { return DeepLink.Track(it, start) }

        return when (segments.firstOrNull()) {
            "watch" -> query["list"]?.takeIf(PLAYLIST_ID::matches)?.let(DeepLink::Playlist)
            "shorts", "embed", "live" -> segments.getOrNull(1)
                ?.takeIf(VIDEO_ID::matches)
                ?.let { DeepLink.Track(it, start) }

            "playlist" -> query["list"]?.takeIf(PLAYLIST_ID::matches)?.let(DeepLink::Playlist)
            "channel" -> segments.getOrNull(1)?.takeIf(CHANNEL_ID::matches)?.let(DeepLink::Channel)
            "results" -> query["search_query"]?.takeIf { it.isNotBlank() }?.let(DeepLink::Search)
            else -> segments.firstOrNull()
                ?.takeIf { it.startsWith("@") && CHANNEL_ID.matches(it) }
                ?.let(DeepLink::Channel)
        }
    }

    /** Accepts both `t=90` and `t=1m30s`. */
    private fun String.toTimeSeconds(): Long? {
        toLongOrNull()?.let { return it.takeIf { seconds -> seconds >= 0 } }
        val match = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?$").find(this) ?: return null
        val (hours, minutes, seconds) = match.destructured
        val total = (hours.toLongOrNull() ?: 0L) * 3600 +
            (minutes.toLongOrNull() ?: 0L) * 60 +
            (seconds.toLongOrNull() ?: 0L)
        return total.takeIf { it > 0L }
    }

    private fun queryParams(rawQuery: String?): Map<String, String> =
        rawQuery.orEmpty()
            .split('&')
            .filter { it.isNotBlank() }
            .mapNotNull { pair ->
                val index = pair.indexOf('=')
                if (index <= 0) return@mapNotNull null
                val key = pair.substring(0, index)
                val value = runCatching {
                    java.net.URLDecoder.decode(pair.substring(index + 1), Charsets.UTF_8.name())
                }.getOrNull() ?: return@mapNotNull null
                key to value
            }
            .toMap()
}
