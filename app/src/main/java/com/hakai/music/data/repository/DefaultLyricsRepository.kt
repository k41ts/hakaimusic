package com.hakai.music.data.repository

import com.hakai.music.core.config.UserPreferences
import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.util.Clock
import com.hakai.music.data.local.dao.LyricsDao
import com.hakai.music.data.local.dao.SettingDao
import com.hakai.music.data.local.entity.SettingEntity
import com.hakai.music.domain.lyrics.Instrumental
import com.hakai.music.domain.lyrics.LyricsCandidate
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
import com.hakai.music.source.lyrics.YouTubeMusicLyrics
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
    private val videoLyrics: YouTubeMusicLyrics,
    private val lyricsDao: LyricsDao,
    private val settingDao: SettingDao,
    private val preferences: UserPreferences,
    private val clock: Clock,
) : LyricsRepository {

    override suspend fun lyricsFor(track: Track): Lyrics? {
        val settings = preferences.settings.first()
        if (!settings.lyricsEnabled) return null
        upgradeCache()

        // A piano or karaoke version shares the song's title, and a lyrics search answers it with
        // the singer's words. It has none.
        if (Instrumental.looksInstrumental(track.title, track.artist)) return null

        cached(track.id)?.let { cached ->
            return cached.withReadings(settings.romanizeLyrics)
        }

        val identity = TrackMetadata.of(track)
        val query = LyricsQuery(
            trackId = track.id,
            title = identity.cleanTitle,
            // A title that names no artist ("Sanctuary" on Joji's channel) is asked with its channel
            // instead. Asking with no artist at all finds every other song of that name first; a
            // channel that is not the artist only costs a second ask by title, below, and the
            // matcher still wants the title and the artist or the length to agree.
            artist = identity.displayArtist
                ?: track.artist?.replace(CHANNEL_DECORATION, "")?.trim()?.ifEmpty { null },
            durationMs = track.durationMs,
        )
        var asked = ask(query)
        var matched = LyricsMatcher.best(query, asked.candidates)
        // The artist YouTube gives is often the uploading channel, which the lyrics database has
        // never heard of. Asking by title alone finds the sheet; the matcher still checks it
        // against the full query.
        if (matched == null && !query.artist.isNullOrBlank()) {
            val byTitle = ask(query.copy(artist = null))
            asked = Asked(asked.candidates + byTitle.candidates, asked.failed && byTitle.failed)
            matched = LyricsMatcher.best(query, asked.candidates)
        }
        // No synced sheet agreed with the song: the words YouTube Music shows for this very video.
        // They are not timed, but they are this recording's and need no guessing.
        if (matched == null) {
            videoLyrics.forVideo(track.id)?.let { words ->
                val lines = LrcParser.parsePlain(words.text)
                if (lines.isNotEmpty()) {
                    matched = Lyrics(
                        trackId = track.id,
                        source = words.source?.let { "YouTube Music · $it" } ?: "YouTube Music",
                        synced = false,
                        lines = lines,
                    )
                    asked = asked.copy(failed = false)
                }
            }
        }
        HakaiLog.info(LogArea.SEARCH) {
            "LYRICS track=${track.id} candidates=${asked.candidates.size} failed=${asked.failed} " +
                "matched=${matched?.source ?: "none"} synced=${matched?.synced}"
        }

        // A lookup that never reached a provider says nothing about the song; remembering it as
        // "no lyrics" is what kept lyrics away for a month after one bad connection.
        if (matched != null || !asked.failed) remember(track.id, matched)
        return matched?.withReadings(settings.romanizeLyrics)
    }

    override suspend fun forget(trackId: String) = lyricsDao.delete(trackId)

    /** Candidates pooled across providers, and whether every provider failed to answer. */
    private data class Asked(val candidates: List<LyricsCandidate>, val failed: Boolean)

    private suspend fun ask(query: LyricsQuery): Asked {
        val answers = providers.map { provider -> provider.search(query) }
        return Asked(answers.filterNotNull().flatten(), answers.all { it == null })
    }

    /**
     * Older builds remembered failed lookups as misses and showed sung lyrics over piano covers.
     * The cache is cleared once when the rules change, so those answers are asked for again.
     */
    private suspend fun upgradeCache() {
        if (settingDao.get(CACHE_RULES_KEY) == CACHE_RULES) return
        lyricsDao.deleteAll()
        settingDao.put(SettingEntity(CACHE_RULES_KEY, CACHE_RULES))
    }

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
        /** A real miss is retried after this: sheets get added to the database all the time. */
        const val MISS_TTL_MS = 3L * 24 * 60 * 60 * 1000
        const val CACHE_RULES_KEY = "lyrics_cache_rules"
        // 3: songs whose title names no artist are now asked with their channel; the misses
        // remembered for them before are asked again.
        const val CACHE_RULES = "3"
        const val NO_SOURCE = "none"
        val CHANNEL_DECORATION = Regex("""\s*(?:-\s*topic|vevo|official(?:\s+(?:channel|music))?)$""", RegexOption.IGNORE_CASE)
        const val MILLIS_PER_MINUTE = 60_000L
        const val MILLIS_PER_SECOND = 1_000L
    }
}
