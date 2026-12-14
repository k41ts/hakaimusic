package com.hakai.music.domain.wrapped

import com.hakai.music.domain.model.ListeningRecord
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.recommendation.TrackMetadata
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

enum class WrappedPeriod { DAY, WEEK, MONTH, YEAR }

data class WrappedRange(val start: Long, val end: Long, val firstDay: LocalDate)

data class TopSong(val track: Track, val plays: Int, val minutes: Double)

data class TopArtist(val name: String, val plays: Int, val minutes: Double, val track: Track)

data class WrappedStats(
    val period: WrappedPeriod,
    val range: WrappedRange,
    val minutes: Double,
    val plays: Int,
    val songs: Int,
    val artists: Int,
    val topSongs: List<TopSong>,
    val topArtists: List<TopArtist>,
    /** Hour of day with the most listening, or null with nothing played. */
    val peakHour: Int?,
    /** Minutes per hour of day, 24 entries. */
    val byHour: List<Double>,
    /** The day with the most minutes, for ranges longer than a day. */
    val biggestDay: Pair<LocalDate, Double>?,
    val streak: Int,
    /** Artists first heard in this range; null with no earlier history to compare against. */
    val newArtists: List<String>?,
    /** Minutes in the range before this one; null with no earlier history. */
    val previousMinutes: Double?,
)

/**
 * Wrapped: what was actually heard over a day, a week, a month or a year.
 *
 * The same rules as the web app's `lib/wrapped.ts`, so the phone and the web show the same numbers
 * for the same history. A start under [MIN_PLAY_MS] is a skip: its seconds count toward the
 * minutes, but it never makes a song or an artist "top".
 */
object Wrapped {

    const val MIN_PLAY_MS = 30_000L
    private const val MINUTE = 60_000.0
    private const val TOP = 5
    private val TOPIC_SUFFIX = Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE)
    private val CREDIT_SPLIT = Regex("""\s*[,&]\s*|\s+(?:x|×|feat\.?|ft\.?|with)\s+""", RegexOption.IGNORE_CASE)

    /** The range of a period, [offset] periods back from the one containing [now]. Weeks start Monday. */
    fun rangeOf(period: WrappedPeriod, now: Long, offset: Int = 0, zone: ZoneId = ZoneId.systemDefault()): WrappedRange {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val first: LocalDate = when (period) {
            WrappedPeriod.DAY -> today.plusDays(offset.toLong())
            WrappedPeriod.WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(offset.toLong())
            WrappedPeriod.MONTH -> today.withDayOfMonth(1).plusMonths(offset.toLong())
            WrappedPeriod.YEAR -> today.withDayOfYear(1).plusYears(offset.toLong())
        }
        val next = when (period) {
            WrappedPeriod.DAY -> first.plusDays(1)
            WrappedPeriod.WEEK -> first.plusWeeks(1)
            WrappedPeriod.MONTH -> first.plusMonths(1)
            WrappedPeriod.YEAR -> first.plusYears(1)
        }
        return WrappedRange(
            start = first.atStartOfDay(zone).toInstant().toEpochMilli(),
            end = next.atStartOfDay(zone).toInstant().toEpochMilli(),
            firstDay = first,
        )
    }

    /** The artist a play counts toward: the first credit, so "Tulus" and "Tulus, Sal Priadi" add up. */
    fun artistOf(track: Track): String {
        val name = TrackMetadata.of(track).displayArtist
            ?: track.artist?.replace(TOPIC_SUFFIX, "")?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Unknown"
        return name.split(CREDIT_SPLIT).first().trim().ifEmpty { name }
    }

    /**
     * The same song uploaded twice is one song. A YouTube Music track keeps its artist in its own
     * field rather than in the title, so its identity has no artist yet; the credited one fills it.
     */
    private fun songKey(track: Track, artist: String): String {
        val id = TrackMetadata.of(track).normalizedTrackId
        return if (id.startsWith("?::")) artist.lowercase().trim() + id.removePrefix("?") else id
    }

    /**
     * An artist is their own channel when the song comes from it, else their name. The channel of
     * a lyrics or label upload belongs to many artists, so it never counts as one of them.
     */
    private fun artistKey(track: Track, name: String): String =
        artistChannel(track, name)?.let { "id:$it" } ?: name.lowercase()

    /**
     * The song's channel when it is the artist's own: their Topic channel, or a channel named
     * after them ("JojiVEVO", "Tulus Official"). Null for a channel that uploads many artists.
     */
    fun artistChannel(track: Track, artist: String): String? {
        val id = track.channelId?.takeIf { ARTIST_PAGE.matches(it) } ?: return null
        val channel = track.artist ?: return null
        if (TOPIC_SUFFIX.containsMatchIn(channel)) return id
        val own = loose(channel.replace(CHANNEL_DECORATION, ""))
        return id.takeIf { own.isNotEmpty() && own == loose(artist) }
    }

    private fun loose(name: String): String =
        java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKC).lowercase().replace(NOT_WORD, "")

    private val ARTIST_PAGE = Regex("""^UC[A-Za-z0-9_-]{22}$""")
    private val CHANNEL_DECORATION = Regex("""\s*(?:-\s*topic|vevo|official(?:\s+(?:channel|music))?)$""", RegexOption.IGNORE_CASE)
    private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")

    private class Tally(val track: Track) {
        var plays = 0
        var minutes = 0.0
    }

    private class ArtistTally(first: String) {
        /** One artist page can be credited as "Tulus" and as "Muhammad Tulus"; the commoner wins. */
        val names = LinkedHashMap<String, Int>().apply { put(first, 0) }
        val name: String get() = names.maxBy { it.value }.key
        var plays = 0
        var minutes = 0.0
        val songs = LinkedHashMap<String, Tally>()
    }

    /**
     * @param log everything available; records outside the range only feed "new artists" and the
     *   comparison with the previous range.
     */
    fun of(
        log: List<ListeningRecord>,
        period: WrappedPeriod,
        now: Long,
        offset: Int = 0,
        zone: ZoneId = ZoneId.systemDefault(),
    ): WrappedStats {
        val range = rangeOf(period, now, offset, zone)
        val previous = rangeOf(period, now, offset - 1, zone)
        val inRange = log.filter { it.event.startedAtMillis in range.start until range.end }

        val songs = LinkedHashMap<String, Tally>()
        val artists = LinkedHashMap<String, ArtistTally>()
        val byHour = DoubleArray(24)
        val byDay = HashMap<LocalDate, Double>()
        var totalMs = 0L
        var plays = 0

        for (record in inRange) {
            val ms = record.event.playDurationMs
            val minutes = ms / MINUTE
            val counted = if (ms >= MIN_PLAY_MS) 1 else 0
            totalMs += ms
            plays += counted
            val at = Instant.ofEpochMilli(record.event.startedAtMillis).atZone(zone)
            byHour[at.hour] += minutes
            byDay.merge(at.toLocalDate(), minutes, Double::plus)

            val name = artistOf(record.track)
            val key = songKey(record.track, name)
            val song = songs.getOrPut(key) { Tally(record.track) }
            song.plays += counted
            song.minutes += minutes

            val artist = artists.getOrPut(artistKey(record.track, name)) { ArtistTally(name) }
            artist.names.merge(name, 1, Int::plus)
            artist.plays += counted
            artist.minutes += minutes
            artist.songs[key] = song
        }

        // One artist reached through several channels, or through their own channel and someone
        // else's upload, is one artist: entries sharing a credited name are joined, into a channel
        // one first.
        val ordered = artists.entries.map { it.key to it.value }.sortedByDescending { it.first.startsWith("id:") }
        artists.clear()
        for ((key, entry) in ordered) {
            val home = artists.values.firstOrNull { kept ->
                kept.names.keys.any { n -> entry.names.keys.any { m -> loose(n) == loose(m) } }
            }
            if (home == null) {
                artists[key] = entry
                continue
            }
            home.plays += entry.plays
            home.minutes += entry.minutes
            entry.names.forEach { (n, count) -> home.names.merge(n, count, Int::plus) }
            home.songs.putAll(entry.songs)
        }

        val byPlays = compareByDescending<Tally> { it.plays }.thenByDescending { it.minutes }
        val topSongs = songs.values.filter { it.plays > 0 }.sortedWith(byPlays).take(TOP)
            .map { TopSong(it.track, it.plays, it.minutes) }
        val topArtists = artists.values.filter { it.plays > 0 }
            .sortedWith(compareByDescending<ArtistTally> { it.minutes }.thenByDescending { it.plays })
            .take(TOP)
            .map { a -> TopArtist(a.name, a.plays, a.minutes, a.songs.values.sortedWith(byPlays).first().track) }

        var streak = 0
        var run = 0
        var day = range.firstDay
        val lastDay = Instant.ofEpochMilli(range.end - 1).atZone(zone).toLocalDate()
        while (!day.isAfter(lastDay)) {
            run = if (byDay.containsKey(day)) run + 1 else 0
            streak = maxOf(streak, run)
            day = day.plusDays(1)
        }

        val earlier = log.filter { it.event.startedAtMillis < range.start }
        val heardBefore = earlier.map { artistKey(it.track, artistOf(it.track)) }.toSet()
        val heardNames = earlier.map { loose(artistOf(it.track)) }.toSet()
        val hasEarlier = earlier.isNotEmpty()
        val previousMs = log.filter { it.event.startedAtMillis in previous.start until previous.end }
            .sumOf { it.event.playDurationMs }

        val peak = byHour.indices.maxByOrNull { byHour[it] } ?: 0
        return WrappedStats(
            period = period,
            range = range,
            minutes = totalMs / MINUTE,
            plays = plays,
            songs = songs.values.count { it.plays > 0 },
            artists = artists.values.count { it.plays > 0 },
            topSongs = topSongs,
            topArtists = topArtists,
            peakHour = if (totalMs > 0) peak else null,
            byHour = byHour.toList(),
            biggestDay = if (period == WrappedPeriod.DAY) null else byDay.maxByOrNull { it.value }?.toPair(),
            streak = if (period == WrappedPeriod.DAY) (if (inRange.isEmpty()) 0 else 1) else streak,
            newArtists = if (hasEarlier) {
                artists.filter { (key, a) -> key !in heardBefore && a.names.keys.none { loose(it) in heardNames } && a.plays > 0 }.map { it.value.name }
            } else {
                null
            },
            previousMinutes = if (hasEarlier) previousMs / MINUTE else null,
        )
    }

    /** A name for when someone listens most. */
    fun listenerKind(hour: Int): String = when {
        hour < 5 -> "Night owl"
        hour < 11 -> "Early riser"
        hour < 17 -> "Daytime listener"
        hour < 21 -> "Evening listener"
        else -> "Late-night listener"
    }
}
