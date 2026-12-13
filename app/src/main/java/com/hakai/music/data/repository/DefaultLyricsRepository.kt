package com.hakai.music.data.repository

import com.hakai.music.core.config.UserPreferences
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.util.Clock
import com.hakai.music.data.local.dao.LyricsDao
import com.hakai.music.data.local.entity.LyricsEntity
import com.hakai.music.domain.lyrics.LrcParser
import com.hakai.music.domain.lyrics.LyricsMatcher
import com.hakai.music.domain.lyrics.LyricsQuery
import com.hakai.music.domain.model.Lyrics
import com.hakai.music.domain.model.LyricsLine
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.recommendation.Romanizer
import com.hakai.music.domain.recommendation.TrackMetadata
import com.hakai.music.domain.repository.LyricsRepository
import com.hakai.music.source.lyrics.LyricsProvider
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Looks lyrics up once and remembers the answer.
 *
 * The query is built from [TrackMetadata], not from the raw upload title: a YouTube title is
 * `YOASOBI - Tabun (Official Audio)`, and asking a lyrics database for that finds nothing. The
 * parsed artist and clean title are the same values the recommendation engine already trusts.
 */
@Singleton
class DefaultLyricsRepository @Inject constructor(
    private val providers: Set<@JvmSuppressWildcards LyricsProvider>,
    private val lyricsDao: LyricsDao,
    private val preferences: UserPreferences,
    private val clock: Clock,
) : LyricsRepository {

    override suspend fun lyricsFor(track: Track): Lyrics? {
        val settings = preferences.settings.first()
        if (!settings.lyricsEnabled) return null

        cached(track.id)?.let { cached ->
            return cached.withReadings(settings.romanizeLyrics)
        }

        val identity = TrackMetadata.of(track)
        val query = LyricsQuery(
            trackId = track.id,
            title = identity.cleanTitle,
            artist = identity.displayArtist,
            durationMs = track.durationMs,
        )
        val candidates = providers.flatMap { provider -> provider.search(query) }
        val matched = LyricsMatcher.best(query, candidates)
        HakaiLog.info(LogArea.SEARCH) {
            "LYRICS track=${track.id} candidates=${candidates.size} " +
                "matched=${matched?.source ?: "none"} synced=${matched?.synced}"
        }

        remember(track.id, matched)
        return matched?.withReadings(settings.romanizeLyrics)
    }

    override suspend fun forget(trackId: String) = lyricsDao.delete(trackId)

    /**
     * A row with no `lines` is a remembered miss, and is honoured for a while rather than forever:
     * sheets get contributed, and a track that had none last month may have one now.
     */
    private suspend fun cached(trackId: String): Lyrics? {
        val row = lyricsDao.find(trackId) ?: return null
        val text = row.lines
        if (text == null) {
            if (clock.nowMillis() - row.fetchedAt > MISS_TTL_MS) {
                lyricsDao.delete(trackId)
                return null
            }
            return Lyrics(trackId = trackId, source = row.source, synced = false, lines = emptyList())
        }
        val lines = if (row.synced) LrcParser.parse(text) else LrcParser.parsePlain(text)
        if (lines.isEmpty()) return null
        return Lyrics(trackId = trackId, source = row.source, synced = row.synced, lines = lines)
    }

    private suspend fun remember(trackId: String, lyrics: Lyrics?) {
        lyricsDao.upsert(
            LyricsEntity(
                trackId = trackId,
                source = lyrics?.source ?: NO_SOURCE,
                synced = lyrics?.synced ?: false,
                lines = lyrics?.let(::asLrc),
                fetchedAt = clock.nowMillis(),
            ),
        )
        lyricsDao.trimTo(CACHE_ENTRIES)
    }

    /**
     * Back to LRC text for storage. Round-tripping through the format the providers speak keeps the
     * cache readable and means the parser, not the schema, owns how a sheet is understood.
     */
    private fun asLrc(lyrics: Lyrics): String = lyrics.lines.joinToString("\n") { line ->
        val start = line.startMs
        if (start == null) {
            line.text
        } else {
            val minutes = start / MILLIS_PER_MINUTE
            val seconds = start % MILLIS_PER_MINUTE / MILLIS_PER_SECOND
            val hundredths = start % MILLIS_PER_SECOND / 10
            "[%02d:%02d.%02d]%s".format(minutes, seconds, hundredths, line.text)
        }
    }

    /**
     * Adds a Latin reading beside each line that has one. Only whole-line readings are produced —
     * see [Romanizer] for why a line containing kanji gets none rather than a guess.
     */
    private fun Lyrics.withReadings(enabled: Boolean): Lyrics {
        if (!enabled || isEmpty) return this
        val read = lines.map { line ->
            val reading = Romanizer.romanize(line.text).firstOrNull()
            if (reading == null || reading.equals(line.text, ignoreCase = true)) {
                line
            } else {
                LyricsLine(startMs = line.startMs, text = line.text, romanized = reading)
            }
        }
        return if (read.none { it.romanized != null }) this else copy(lines = read)
    }

    private companion object {
        const val CACHE_ENTRIES = 500
        const val MISS_TTL_MS = 30L * 24 * 60 * 60 * 1000
        const val NO_SOURCE = "none"
        const val MILLIS_PER_MINUTE = 60_000L
        const val MILLIS_PER_SECOND = 1_000L
    }
}
