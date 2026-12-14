package com.hakai.music.domain.recommendation

import com.hakai.music.domain.model.Track
import com.hakai.music.domain.text.TextKeys

/** How much the artist attribution on a track can be trusted. */
enum class MetadataConfidence {
    /** The title carried a recognisable `Artist - Title` shape, so the artist is a real reading. */
    PARSED_TITLE,

    /**
     * The title names no artist, but the track is a YouTube Music song or a "- Topic" upload, whose
     * artist field is the artist YouTube credits rather than whoever uploaded it.
     */
    CREDITED,

    /** No usable pattern. The artist is genuinely unknown; the uploader is *not* substituted for it. */
    UNKNOWN,
}

/**
 * What the recommendation engine is allowed to believe about a track.
 *
 * This type exists because of one concrete defect. The catalogue is ordinary YouTube search, and
 * `RendererParser` fills [Track.artist] from `ownerText` / `longBylineText` — the **channel that
 * uploaded the video**. So "Golden Network" and "PHONK Club" were being treated as artists, artist
 * affinity was really uploader affinity, and candidate generation searched the uploader's name. The
 * result was a Top Daily full of one channel's uploads.
 *
 * Here the two are separated for good: [artists] is an artist reading, [uploader] is a channel, and
 * nothing may quietly promote one into the other. When the title yields no artist, [artists] is
 * empty and [confidence] says [MetadataConfidence.UNKNOWN] — an honest gap rather than an invented
 * name.
 *
 * What is genuinely available from this source is title, uploader, channel id, thumbnail, duration
 * and video id. There is no artist field, no album and no genre; [styles] and [language] are derived
 * from the track's own text and are the weak stand-ins described in
 * `docs/reference/recommendations.md`.
 */
data class TrackIdentity(
    val trackId: String,
    /** Normalised lowercase artist keys, primary first. Empty when the title yielded nothing. */
    val artists: List<String>,
    /** The primary artist as written, for explanations and any future UI. */
    val displayArtist: String?,
    /** The title with the artist prefix and the decoration removed. */
    val cleanTitle: String,
    /** The uploading channel. A weak signal, never an artist. */
    val uploader: String?,
    val uploaderId: String?,
    val language: LanguageSignal,
    val styles: Set<String>,
    val confidence: MetadataConfidence,
    /**
     * The song this upload is *of*, rather than the upload itself.
     *
     * `Tabun`, `Tabun (Official Audio)`, `Tabun (Lyrics)` and a Topic upload of Tabun are four video
     * ids and one song, so they share this key. Meaningful variants do not: a live or acoustic
     * version is a different recording and keeps its own key.
     *
     *     yoasobi::tabun
     *     yoasobi::tabun::live
     *     ?::barudak phonk terror      ← artist unknown, so the title alone carries it
     */
    val normalizedTrackId: String,
    /**
     * Every identity this upload legitimately answers to, including [normalizedTrackId].
     *
     * A bilingual title names one song twice — `あの夢をなぞって・Tracing That Dream` — and which
     * half a given upload keeps is arbitrary. Discarding one of them, which is what this used to
     * do, meant a bilingual upload and an English-only upload of the same song never matched.
     * Keeping both sides is what lets them.
     *
     * A title in a phonetic non-Latin script also contributes its Latin reading, so
     * `YOASOBI「あの夢をなぞって」` and a romaji upload of the same song meet. See [Romanizer] for
     * which scripts that covers and why Han is not one of them: `群青` and `Gunjou` share no alias
     * and stay separate, deliberately.
     */
    val aliasTrackIds: Set<String>,
    /** Live, acoustic, remix… — null for the plain studio version. */
    val variant: String?,
) {
    val primaryArtist: String? get() = artists.firstOrNull()

    /**
     * The song without its variant: `yoasobi::群青::live` and `yoasobi::群青` share this.
     *
     * Variants are worth keeping apart in a *pool* — a live take is a different recording someone
     * may want. They are not worth queueing behind the studio version the listener just started,
     * which is what this is for.
     */
    val baseTrackId: String
        get() = normalizedTrackId.withoutVariant()

    /** Every alias with its variant suffix removed, for excluding a seed's own other takes. */
    val baseAliasIds: Set<String>
        get() = aliasTrackIds.map { it.withoutVariant() }.toSet()

    private fun String.withoutVariant(): String =
        variant?.let { removeSuffix("::" + it) } ?: this

    /**
     * Whether two identities may be collapsed into one.
     *
     * With a known artist the keys are enough. Without one the title is doing all the work, so a
     * duration check guards against two unrelated uploads that happen to share a generic name.
     */
    fun isSameTrackAs(other: TrackIdentity, durationsMatch: Boolean): Boolean {
        // Exact equality on some shared alias — never fuzzy similarity, and never artist plus
        // duration, which merged different songs when it was tried.
        if (aliasTrackIds.none { it in other.aliasTrackIds }) return false
        val artistKnown = artists.isNotEmpty() && other.artists.isNotEmpty()
        return artistKnown || durationsMatch
    }
}

/**
 * Reads a [TrackIdentity] out of the only text the catalogue gives us.
 *
 * Music uploads follow a strong convention — `Artist - Title (Official Video)` — and that convention
 * is the one real source of artist attribution available here. Everything this object does is
 * conservative: it only claims an artist when the shape is actually present, and it strips the
 * decoration that would otherwise fragment the same artist across a dozen keys.
 */
object TrackMetadata {

    /** The separators that divide artist from title, longest first so ` - ` wins over `-`. */
    private val TITLE_SEPARATORS = listOf(" — ", " – ", " ~ ", " | ", " - ", " – ")

    /** Splits a credit list: `A, B & C`, `A x B`, `A feat. B`. */
    private val ARTIST_SPLIT = Regex(
        """\s*(?:,|&|;|/|\bx\b|\bX\b|\bvs\.?\b|\bfeat\.?\b|\bft\.?\b|\bwith\b)\s*""",
    )

    /**
     * Words that mean the left-hand side was never an artist. `Top 50 - Best hits` is a compilation,
     * not a credit, and treating "Top 50" as an artist poisons the profile.
     */
    private val NOT_AN_ARTIST = setOf(
        "album", "audio", "best", "compilation", "cover", "full", "hits", "hour", "hours", "live",
        "lyrics", "mix", "music", "new", "nonstop", "official", "playlist", "top", "video",
    )

    /**
     * Words that describe the *upload*, not the recording. Removed before two titles are compared,
     * because they are exactly what differs between four uploads of one song.
     */
    private val UPLOAD_NOISE = listOf(
        "official music video", "official lyric video", "official video", "official audio",
        "official mv", "official visualizer", "official", "music video", "lyric video",
        "lyrics video", "lyrics", "lyric", "visualizer", "audio", "video", "mv", "hd", "hq",
        "4k", "1080p", "720p", "full version", "full", "topic", "re-upload", "reupload",
        "color coded", "colorcoded", "sub indo", "vietsub", "engsub", "eng sub", "english sub",
        "terjemahan", "with lyrics", "letra", "legendado", "lirik", "sub español",
    ).sortedByDescending { it.length }

    /**
     * Words that describe a *different recording*. Kept, because collapsing a live take into the
     * studio version would lose something the listener chose.
     */
    private val VARIANT_MARKERS = listOf(
        "live", "acoustic", "remix", "instrumental", "karaoke", "cover", "unplugged",
        "orchestral", "piano version", "slowed", "sped up", "nightcore", "8d", "reverb",
        "demo", "rehearsal",
    ).sortedByDescending { it.length }

    /**
     * A bilingual title: `あの夢をなぞって・Tracing that Dream`, `群青 / Gunjou`.
     *
     * Japanese uploads routinely carry the English title alongside the original, and whether they do
     * varies between uploads of the same song — which is exactly how two entries for one track got
     * into a real queue. The first title is kept; the alternate is dropped.
     */
    /**
     * The separators a bilingual title uses. A hyphen is deliberately absent: it is the artist
     * separator, and splitting on it would turn ordinary titles into spurious aliases.
     */
    private val BILINGUAL_SEPARATOR = Regex("""[・･／/｜|]""")

    /**
     * A featured-artist clause. `Rockabye (Lyrics) feat. Sean Paul` and `Rockabye [Official Video]`
     * are the same song, and leaving the credit in the title key kept them apart — a duplicate that
     * showed up in a real queue.
     */
    private val FEATURING = Regex(WORD_START + """(?:feat|ft|featuring|w/)\.?\s.*$""", RegexOption.IGNORE_CASE)

    /** Word boundaries that also respect non-Latin scripts, which Java's own does not. */
    private const val WORD_START = """(?<![\p{L}\p{N}])"""
    private const val WORD_END = """(?![\p{L}\p{N}])"""

    /** `Artist「Song」` and `Artist『Song』`, the usual shape for Japanese music uploads. */
    private val BRACKET_CREDIT = Regex("""^([^「『]{1,60}?)[「『]([^」』]{1,80})[」』]""")

    private const val MAX_ARTIST_WORDS = 6
    private const val MAX_ARTISTS = 3

    /** Exactly the fields [compute] reads, so two tracks equal here always parse the same. */
    private data class CacheKey(val id: String, val title: String, val artist: String?, val channelId: String?)

    private const val CACHE_SIZE = 2_048

    /**
     * Parsed identities, most recently used last.
     *
     * Parsing is pure but not cheap — several regexes, decoration stripping and romanisation — and
     * the same tracks come through over and over: every taste-profile rebuild re-reads the whole
     * listening log, which is mostly repeats, and the ranker parsed each candidate twice (once
     * itself, once inside [ContentClassifier.classify]). Bounded, so a long session cannot grow it.
     */
    private val cache = object : LinkedHashMap<CacheKey, TrackIdentity>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, TrackIdentity>?): Boolean =
            size > CACHE_SIZE
    }

    fun of(track: Track): TrackIdentity {
        val key = CacheKey(track.id, track.title, track.artist, track.channelId)
        synchronized(cache) { cache[key]?.let { return it } }
        val identity = compute(track)
        synchronized(cache) { cache[key] = identity }
        return identity
    }

    private fun compute(track: Track): TrackIdentity {
        val uploader = track.artist?.trim()?.takeIf { it.isNotEmpty() }
        val (artistPart, titlePart) = split(track.title)

        val titleArtists = artistPart?.let(::parseArtists).orEmpty()
        val artists = titleArtists.ifEmpty { creditedArtists(track) }
        val cleanTitle = titlePart.stripDecoration().ifBlank { track.title }

        // The variant is looked for across the whole title: "Tabun (Live)" and "Tabun - Live at
        // Budokan" both mean a live recording.
        val variant = VARIANT_MARKERS.firstOrNull { marker ->
            track.title.lowercase().containsWord(marker)
        }
        val artistKey = artists.firstOrNull()?.canonical().orEmpty().ifEmpty { "?" }
        val titleAliases = titleAliases(cleanTitle)
        val titleKey = titleAliases.firstOrNull().orEmpty().ifEmpty { "?" }

        return TrackIdentity(
            trackId = track.id,
            artists = artists.map { it.lowercase() },
            displayArtist = artists.firstOrNull(),
            cleanTitle = cleanTitle,
            uploader = uploader,
            uploaderId = track.channelId,
            // Read from the track's own text, not from the uploader: a channel name is usually
            // Latin even when everything it publishes is not.
            language = LanguageSignal.detect(track.title),
            styles = StyleTags.of(track.title),
            confidence = when {
                titleArtists.isNotEmpty() -> MetadataConfidence.PARSED_TITLE
                artists.isNotEmpty() -> MetadataConfidence.CREDITED
                else -> MetadataConfidence.UNKNOWN
            },
            normalizedTrackId = identityOf(artistKey, titleKey, variant),
            aliasTrackIds = titleAliases
                .map { alias -> identityOf(artistKey, alias, variant) }
                .toSet()
                .ifEmpty { setOf(identityOf(artistKey, titleKey, variant)) },
            variant = variant,
        )
    }

    private fun identityOf(artistKey: String, titleKey: String, variant: String?): String =
        listOfNotNull(artistKey, titleKey.ifEmpty { "?" }, variant).joinToString("::")

    /**
     * The normalised title keys one upload answers to, most canonical first.
     *
     * A bilingual title yields two; anything else yields one. "Bilingual" is decided by script, not
     * by punctuation alone — `Rock / Pop Mix` is one title in one language and stays one alias,
     * where `あの夢をなぞって・Tracing That Dream` is plainly the same name written twice.
     */
    private fun titleAliases(cleanTitle: String): List<String> {
        val whole = cleanTitle.stripUploadNoise()
        val parts = whole.split(BILINGUAL_SEPARATOR)
            .map { it.stripUploadNoise() }
            .filter { it.isNotBlank() }

        // Two sides in the same script are one title that happens to contain a slash.
        val bilingual = parts.size >= 2 && parts.map { LanguageSignal.detect(it) }.distinct().size >= 2
        val written = if (bilingual) parts else listOf(whole)

        // The written forms come first, so the primary key stays the title as published; readings
        // are aliases the same song may also be filed under, never its identity.
        return (written + written.flatMap { Romanizer.romanize(it) })
            .mapNotNull { form -> form.canonical().takeIf { it.isNotEmpty() } }
            .distinct()
    }

    /**
     * Strips the upload-describing words a title is decorated with, leaving what the recording is.
     * Deterministic and order-independent: the longest phrases go first so "official music video"
     * is removed whole rather than leaving "music" behind.
     */
    private fun String.stripUploadNoise(): String {
        var result = lowercase().replace(FEATURING, "")
        UPLOAD_NOISE.forEach { noise -> result = result.replace(noise, " ") }
        return result.trim()
    }

    private fun String.canonical(): String = TextKeys.canonical(this)

    /** Substring matching would make "livestream" a live recording and "demoness" a demo. */
    private fun String.containsWord(word: String): Boolean =
        Regex(WORD_START + Regex.escape(word) + WORD_END).containsMatchIn(this)

    /** @return artist side and title side, or null artist side when the title has no credit shape. */
    private fun split(title: String): Pair<String?, String> {
        // Japanese music uploads bracket the song rather than dashing it off: YOASOBI「アイドル」 is
        // the same shape as "YOASOBI - Idol", and without this every one of them read as having no
        // artist at all.
        BRACKET_CREDIT.find(title)?.let { match ->
            val artist = match.groupValues[1].trim()
            val song = match.groupValues[2].trim()
            if (artist.isNotEmpty() && song.isNotEmpty()) return artist to song
        }
        val separator = TITLE_SEPARATORS.firstOrNull { title.contains(it) } ?: return null to title
        val index = title.indexOf(separator)
        val left = title.take(index).trim()
        val right = title.drop(index + separator.length).trim()
        // A credit needs something on both sides; `- Title` and `Artist -` are neither.
        if (left.isEmpty() || right.isEmpty()) return null to title
        return left to right
    }

    /**
     * The artist field, when it is a credit rather than a channel: on a YouTube Music song, whose
     * square album art comes from Google's image server where an upload's is a video frame from
     * `i.ytimg.com`, and on a "- Topic" upload, which YouTube makes for the artist's releases.
     *
     * "Golden Network" or "Phonk Club" uploading a song is neither, and stays an uploader: those are
     * plain YouTube uploads with a video frame for a thumbnail.
     */
    private fun creditedArtists(track: Track): List<String> {
        val field = track.artist?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val topic = TOPIC_SUFFIX.find(field)
        if (topic != null) return parseArtists(field.take(topic.range.first))
        val art = track.thumbnailUrl ?: return emptyList()
        return if (MUSIC_ART.containsMatchIn(art)) parseArtists(field) else emptyList()
    }

    private val TOPIC_SUFFIX = Regex("""\s+-\s+Topic$""")
    private val MUSIC_ART = Regex("""^https://(lh3|yt3)\.googleusercontent\.com/""")

    private fun parseArtists(raw: String): List<String> {
        val cleaned = raw.stripDecoration()
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split(ARTIST_SPLIT)
            .map { it.trim().trim('-', '–', '—', '·', '.') }
            .filter { it.isValidArtist() }
            .distinctBy { it.lowercase() }
            .take(MAX_ARTISTS)
    }

    /**
     * Rejects the things that sit where an artist would but are not one: numbers, single letters,
     * and the compilation vocabulary above.
     */
    private fun String.isValidArtist(): Boolean {
        if (length < 2 || length > 60) return false
        if (none { it.isLetter() }) return false
        val words = lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > MAX_ARTIST_WORDS) return false
        // "Top 50", "Best Of 2025" — a credit needs at least one word that is neither a number nor
        // part of the compilation vocabulary. A digit cannot carry a name.
        return words.any { word -> word !in NOT_AN_ARTIST && word.any(Char::isLetter) }
    }

    private fun String.stripDecoration(): String = TextKeys.undecorated(this)
}
