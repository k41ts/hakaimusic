package com.hakai.music.source.lyrics

import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.di.IoDispatcher
import com.hakai.music.domain.lyrics.LyricsCandidate
import com.hakai.music.domain.lyrics.LyricsQuery
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * [LRCLIB](https://lrclib.net) — an open, key-less lyrics database.
 *
 * Chosen as the first provider because it asks for nothing: no account, no API key, no token that
 * would have to be shipped in the APK or minted at runtime. It publishes plain and synced sheets
 * with a duration for each, which is exactly what
 * [com.hakai.music.domain.lyrics.LyricsMatcher] needs to reject the wrong ones.
 *
 * Only the track title and artist leave the device, and only when the user has lyrics switched on.
 * No identifier of any kind is sent, and the response is not attributed to anyone.
 */
@Singleton
class LrcLibProvider @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : LyricsProvider {

    override val name: String = NAME

    /**
     * A failure here is not an error worth surfacing: the track simply has no lyrics as far as the
     * user is concerned, and a lyrics panel is not worth an error state that interrupts playback.
     */
    override suspend fun search(query: LyricsQuery): List<LyricsCandidate>? =
        withContext(ioDispatcher) {
            runCatching { fetch(query) }
                .onFailure { failure ->
                    HakaiLog.warn(LogArea.SEARCH, "lrclib lookup failed", failure)
                }
                .getOrNull()
        }

    private fun fetch(query: LyricsQuery): List<LyricsCandidate>? {
        val request = Request.Builder()
            .url(searchUrl(query))
            // The service asks clients to identify themselves so it can tell traffic apart.
            .header("User-Agent", USER_AGENT)
            .build()
        return okHttpClient.newCall(request).execute().use { response ->
            // A 404 is "nothing found"; anything else from the server is a failure to ask.
            if (response.code == 404) return emptyList()
            if (!response.isSuccessful) return null
            json.decodeFromString<List<Record>>(response.body.string()).mapNotNull { it.toCandidate() }
        }
    }

    /**
     * The free-text `q` endpoint rather than the exact-match one: an exact match wants the album
     * name and a duration that agree to the second, and neither is reliably known here — the
     * catalogue is YouTube uploads, where the duration includes whatever intro the uploader added.
     * Matching is done locally instead, where the whole candidate list can be weighed.
     */
    private fun searchUrl(query: LyricsQuery): String {
        val terms = listOfNotNull(query.artist?.takeIf { it.isNotBlank() }, query.title)
            .joinToString(" ")
        return SEARCH_URL + "?q=" + URLEncoder.encode(terms, "UTF-8")
    }

    @Serializable
    private data class Record(
        @SerialName("trackName") val trackName: String? = null,
        @SerialName("artistName") val artistName: String? = null,
        @SerialName("albumName") val albumName: String? = null,
        @SerialName("duration") val durationSeconds: Double? = null,
        @SerialName("instrumental") val instrumental: Boolean = false,
        @SerialName("plainLyrics") val plainLyrics: String? = null,
        @SerialName("syncedLyrics") val syncedLyrics: String? = null,
    ) {
        fun toCandidate(): LyricsCandidate? {
            val title = trackName?.takeIf { it.isNotBlank() } ?: return null
            return LyricsCandidate(
                source = NAME,
                title = title,
                artist = artistName,
                album = albumName,
                durationMs = durationSeconds?.takeIf { it > 0 }?.times(1000)?.toLong(),
                plain = plainLyrics,
                synced = syncedLyrics,
                // Kept, not dropped: it is the evidence that a same-titled sheet is for another
                // recording.
                instrumental = instrumental,
            )
        }
    }

    private companion object {
        const val NAME = "LRCLIB"
        const val SEARCH_URL = "https://lrclib.net/api/search"
        const val USER_AGENT = "HakaiMusic (https://github.com/k41ts/HakaiMusic)"
    }
}
