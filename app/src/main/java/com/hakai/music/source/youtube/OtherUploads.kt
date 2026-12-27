package com.hakai.music.source.youtube

import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.util.Clock
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.recommendation.MetadataConfidence
import com.hakai.music.domain.recommendation.TrackMetadata
import com.hakai.music.source.api.MediaSource
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.CancellationException

/**
 * Other uploads of a song YouTube will not play: the official audio, the video, a lyric video.
 * The song in the queue stays the one the listener chose; only where its sound comes from changes.
 */
@Singleton
class OtherUploads @Inject constructor(
    private val source: MediaSource,
    private val clock: Clock,
) {

    private class Found(val ids: List<String>, val atMillis: Long)

    @Volatile
    private var queue: Map<String, Track> = emptyMap()
    private val found = ConcurrentHashMap<String, Found>()
    private val failedAt = ConcurrentHashMap<String, Long>()
    private val distrusted = ConcurrentHashMap.newKeySet<String>()

    /** The songs that may need this. A resolver is only ever given an id, which cannot be searched for. */
    fun remember(tracks: List<Track>) {
        if (tracks.isNotEmpty()) queue = tracks.associateBy { it.id }
    }

    /** The song's own upload broke off while playing, so the others go first from now on. */
    fun distrust(trackId: String) {
        distrusted += trackId
    }

    fun isDistrusted(trackId: String): Boolean = trackId in distrusted

    /** Ids to try, best first. Kept, so that reopening the song asks for the same file again. */
    suspend fun of(trackId: String): List<String> {
        found[trackId]?.takeIf { clock.nowMillis() - it.atMillis < KEEP_MS }?.let { return it.ids }
        // The player asks several times over while it gives up on a song; each wait would add up.
        failedAt[trackId]?.takeIf { clock.nowMillis() - it < RETRY_MS }?.let { return emptyList() }
        val wanted = queue[trackId] ?: return emptyList()
        val results = try {
            source.search(query(wanted), null, SearchFilter.ALL).results
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            HakaiLog.warn(LogArea.RESOLVE, "looking for another upload failed", failure)
            failedAt[trackId] = clock.nowMillis()
            return emptyList()
        }
        val ids = results.filterIsInstance<SearchResult.TrackResult>()
            .map { it.track }
            .filter { isSameRecording(wanted, it) }
            .map { it.id }
            .take(MAX_UPLOADS)
        found[trackId] = Found(ids, clock.nowMillis())
        return ids
    }

    /** Puts the one that played in front, or drops them all when none did. */
    fun settle(trackId: String, played: String?) {
        found[trackId] = Found(listOfNotNull(played), clock.nowMillis())
    }

    /** The upload standing in for this song, if one is. */
    fun playing(trackId: String): String? = found[trackId]?.ids?.singleOrNull()

    companion object {
        private const val MAX_UPLOADS = 2
        private const val RETRY_MS = 60_000L
        private const val KEEP_MS = 30L * 60 * 1000

        /** Playback carries on from the same second, so the two have to be the same length. */
        private const val MAX_LENGTH_GAP_MS = 2_500L

        private val WORDS = Regex("[^\\p{L}\\p{N}]+")
        private val SPED_UP = Regex("\\b(?:speed\\s*up|sped-?\\s*up)\\b")

        /** Words uploads differ in without being different songs. */
        private val NOISE = setOf(
            "official", "music", "video", "audio", "lyric", "lyrics", "lirik", "visualizer", "mv", "hd", "hq",
            "4k", "topic", "vevo", "tiktok", "version", "the", "sped", "speed", "up",
        )

        /** Words that make it another recording when only one of the two titles has them. */
        private val OTHER_RECORDING = setOf(
            "version", "ver", "remaster", "remastered", "mix", "edit", "cover", "parody", "reaction", "piano", "guitar",
            "tutorial", "bass", "boosted", "slowed", "reverb", "extended", "loop", "tribute",
        )

        /** Uploads word these clauses each in their own way, or leave them out. */
        private val CLAUSE = Regex("[(\\[]\\s*(?:from|feat|ft|featuring)\\b[^)\\]]*[)\\]]")

        /** Sped-up uploads say this or not for one and the same edit. */
        private val TIKTOK_VERSION = Regex("tik\\s*tok\\s+version")

        private fun query(track: Track): String {
            val credited = TrackMetadata.of(track).confidence == MetadataConfidence.CREDITED
            return if (credited) "${track.title} ${track.artist.orEmpty()}" else track.title
        }

        private fun words(text: String): Set<String> =
            text.lowercase().replace(CLAUSE, " ").split(WORDS).filterTo(mutableSetOf()) { it.isNotEmpty() && it !in NOISE }

        private fun recordingWords(track: Track): Set<String> =
            track.title.lowercase().replace(TIKTOK_VERSION, " ").split(WORDS)
                .filterTo(mutableSetOf()) { it in OTHER_RECORDING }

        private fun version(track: Track): String? =
            if (SPED_UP.containsMatchIn(track.title.lowercase())) "sped up" else TrackMetadata.of(track).variant

        /**
         * The same song, artist, version and length. Strict on purpose: a wrong guess here plays
         * a different song under this one's name, which is worse than not playing it.
         */
        internal fun isSameRecording(wanted: Track, other: Track): Boolean {
            if (wanted.id == other.id || version(wanted) != version(other)) return false
            val length = wanted.durationMs ?: return false
            if (abs(length - (other.durationMs ?: return false)) > MAX_LENGTH_GAP_MS) return false
            val identity = TrackMetadata.of(wanted)
            // A title that names no artist, from a channel that is not one either, says too little.
            val artist = identity.artists.firstOrNull() ?: return false
            if (recordingWords(wanted) != recordingWords(other)) return false
            val needed = words(wanted.title) + words(artist)
            return needed.isNotEmpty() && words("${other.title} ${other.artist.orEmpty()}").containsAll(needed)
        }
    }
}
