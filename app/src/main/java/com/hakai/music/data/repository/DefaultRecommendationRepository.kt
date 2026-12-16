package com.hakai.music.data.repository

import com.hakai.music.core.logging.HakaiLog
import com.hakai.music.core.logging.LogArea
import com.hakai.music.core.util.Clock
import com.hakai.music.data.local.CandidatePoolStore
import com.hakai.music.di.IoDispatcher
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchPage
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.recommendation.TrackIdentity
import com.hakai.music.domain.model.UpNextMode
import com.hakai.music.domain.ranking.TopDailyRanker
import com.hakai.music.domain.recommendation.ContentClassifier
import com.hakai.music.domain.recommendation.Candidate
import com.hakai.music.domain.recommendation.CandidatePoolDiagnostics
import com.hakai.music.domain.recommendation.CandidateSource
import com.hakai.music.domain.recommendation.LanguageSignal
import com.hakai.music.domain.recommendation.RankedRecommendations
import com.hakai.music.domain.recommendation.RecommendationRanker
import com.hakai.music.domain.recommendation.QueueContext
import com.hakai.music.domain.recommendation.RecommendationExplanation
import com.hakai.music.domain.recommendation.RecommendationSurface
import com.hakai.music.domain.recommendation.RecommendationWeights
import com.hakai.music.domain.recommendation.StyleTags
import com.hakai.music.domain.recommendation.TasteInputs
import com.hakai.music.domain.recommendation.TasteProfile
import com.hakai.music.domain.recommendation.TasteProfileBuilder
import com.hakai.music.domain.recommendation.TrackMetadata
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.domain.repository.PlaybackController
import com.hakai.music.domain.repository.RecommendationFeedbackRepository
import com.hakai.music.domain.repository.RecommendationRepository
import com.hakai.music.domain.repository.Recommendations
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Local-first recommendations, assembled from the user's own signals and the catalogue the app
 * already has.
 *
 * The pipeline is short, one-directional and shared by every surface:
 *
 *     signals → taste profile → candidate generation → filtering → ranking → diversity/exploration
 *
 * **Candidates never come from one place.** Related tracks, artists parsed out of titles, style
 * words and the dominant script each contribute, and a track found by several of them ranks higher
 * for the agreement. This replaces the previous behaviour, where the only network strategy was a
 * search for the "artist" field — which the catalogue fills with the *uploading channel*, so Home
 * filled up with one channel's uploads. Artists now come from [TrackMetadata]; the uploader is a
 * separate, weak signal.
 *
 * The profile is recomputed on every change to any signal, so a track finishing reorders the
 * ranking immediately. The *pool* is not: fetching candidates costs network requests, so it is
 * refreshed only when the questions worth asking change.
 *
 * No relationship between any two artists is hard-coded. Everything the user has not played
 * themselves arrives from the catalogue's own search and related-tracks endpoints.
 */
@Singleton
class DefaultRecommendationRepository @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val feedbackRepository: RecommendationFeedbackRepository,
    private val catalogRepository: CatalogRepository,
    private val playbackController: PlaybackController,
    private val poolStore: CandidatePoolStore,
    private val clock: Clock,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : RecommendationRepository {

    /**
     * When this sitting began. The repository is a singleton, so this is the process start — a good
     * enough definition of "now" for session taste, and one that needs no extra bookkeeping.
     */
    private val sessionStartedAt = clock.nowMillis()

    private val _lastQueueExplanations = MutableStateFlow<List<RecommendationExplanation>>(emptyList())
    override val lastQueueExplanations: StateFlow<List<RecommendationExplanation>> =
        _lastQueueExplanations.asStateFlow()

    private val poolLock = Mutex()
    private var cachedSignature: String? = null
    private var cachedPool: List<Candidate> = emptyList()
    private var cachedPoolIsStale = false

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeRecommendations(
        topDailyLimit: Int,
        curatedLimit: Int,
    ): Flow<Recommendations> = combine(
        libraryRepository.observeListeningLog(clock.nowMillis() - PROFILE_WINDOW_MS),
        libraryRepository.observeFavorites(),
        libraryRepository.observeAllPlaylistTracks(),
        libraryRepository.observeSearchHistory(SEARCH_HISTORY_LIMIT),
        feedbackRepository.observeNotInterested(),
    ) { listening, favorites, playlistTracks, searches, rejections ->
        TasteInputs(
            listening = listening,
            favorites = favorites,
            playlistTracks = playlistTracks,
            searches = searches.map { it.query },
            rejections = rejections,
            sessionStartedAtMillis = sessionStartedAt,
        )
    }
        .combine(
            // The session has to include what is playing, not only what has finished playing.
            playbackController.state
                .map { it.track }
                .distinctUntilChanged { a, b -> a?.id == b?.id },
        ) { inputs, nowPlaying -> inputs.copy(nowPlaying = nowPlaying) }
        // Every emission carries the whole of Home, never one section at a time: its sections live
        // in a lazy list, and a section that appears later is inserted above the scroll anchor.
        // A stored pool is emitted first so a relaunch has music on screen without waiting for the
        // catalogue; the refreshed one follows only when it actually says something different.
        .transformLatest { inputs ->
            val profile = TasteProfileBuilder.build(inputs, clock.nowMillis())
            val signature = profile.signature()
            val stored = storedPool(signature)
            if (stored != null) {
                emit(compose(inputs, profile, stored.candidates, topDailyLimit, curatedLimit))
            }
            if (stored == null || stored.stale) {
                if (stored == null) emitLocalOnly(inputs, profile, topDailyLimit, curatedLimit)
                val fresh = refreshPool(profile, signature)
                // A refresh that came back empty is a failed refresh, not an empty Home: what is
                // already on screen stays there.
                val worthEmitting = stored == null ||
                    (fresh.isNotEmpty() && fresh.trackIds() != stored.candidates.trackIds())
                if (worthEmitting) {
                    emit(compose(inputs, profile, fresh, topDailyLimit, curatedLimit))
                }
            }
        }
        .flowOn(ioDispatcher)

    /**
     * Home built from this device alone, with no candidates at all.
     *
     * Used only when there is no stored pool to rank — a first launch, or the first launch after
     * the listener's seeds moved. The listening log is already in memory by this point, so the
     * ranking it produces costs nothing, and showing it beats showing a spinner for as long as the
     * catalogue takes to answer. Discovery is empty here by construction: everything it would hold
     * comes from the pool, and the refreshed emission that follows fills it in.
     */
    private suspend fun FlowCollector<Recommendations>.emitLocalOnly(
        inputs: TasteInputs,
        profile: TasteProfile,
        topDailyLimit: Int,
        curatedLimit: Int,
    ) {
        if (!profile.isPersonal) return
        val local = compose(inputs, profile, emptyList(), topDailyLimit, curatedLimit)
        if (local.topDaily.isNotEmpty()) emit(local)
    }

    override suspend fun youMightAlsoLike(seed: Track, limit: Int): RankedRecommendations =
        seeded(seed, limit, RecommendationSurface.YOU_MIGHT_ALSO_LIKE)

    override suspend fun queueFor(seed: Track, limit: Int): RankedRecommendations =
        seeded(seed, limit, RecommendationSurface.QUEUE)

    override suspend fun queueFor(seed: Track, limit: Int, mode: UpNextMode): RankedRecommendations {
        val identity = TrackMetadata.of(seed)
        // No artist to tell apart from the rest: the plain queue is the honest answer to both.
        if (identity.artists.isEmpty()) return seeded(seed, limit, RecommendationSurface.QUEUE)
        return when (mode) {
            UpNextMode.SIMILAR -> radio(seed, identity, limit)
            // An artist runs out of distinct songs quickly; similar picks keep the music going.
            UpNextMode.ARTIST -> {
                val own = fromArtist(seed, identity, limit)
                if (own.tracks.size >= limit / 2) {
                    own
                } else {
                    val similar = radio(seed, identity, limit - own.tracks.size)
                    RankedRecommendations(own.tracks + similar.tracks, own.explanations + similar.explanations)
                }
            }
        }
    }

    /**
     * Songs like [seed] by other artists: YouTube Music's own radio for the song, in its order.
     *
     * Nothing else is mixed in. The taste pool behind Home is the week's hits, and folding it in is
     * what put "As It Was" and "Starboy" behind "Glimpse of Us": the radio follows the song's mood,
     * the pool does not. The listener's own "Not interested" and non-music still drop out.
     */
    private suspend fun radio(seed: Track, identity: TrackIdentity, limit: Int): RankedRecommendations =
        withContext(ioDispatcher) {
            val profile = profileNow(nowPlaying = seed)
            val excluded = identity.aliasTrackIds + identity.baseAliasIds
            val seen = mutableSetOf<String>()
            val tracks = orEmpty { catalogRepository.getRelated(seed.id, null).tracks() }
                .asSequence()
                .filter { it.id != seed.id && !profile.isRejected(it.id) }
                .filter { ContentClassifier.classify(it).type.isMusic }
                .filter { !isByArtist(it, identity) }
                .filter { track ->
                    val same = TrackMetadata.of(track)
                    same.normalizedTrackId !in excluded && seen.add(same.normalizedTrackId)
                }
                .take(limit)
                .toList()
            HakaiLog.info(LogArea.SEARCH) { "radio for ${seed.id}: ${tracks.size} songs" }
            RankedRecommendations(tracks, emptyList())
        }

    /**
     * More by the seed's artist: their songs searched for directly, ranked by the same engine with
     * the spreading-out of one artist switched off, and only songs by that artist kept.
     */
    private suspend fun fromArtist(seed: Track, identity: TrackIdentity, limit: Int): RankedRecommendations =
        withContext(ioDispatcher) {
            val profile = profileNow(nowPlaying = seed)
            val query = identity.displayArtist ?: identity.artists.first()
            val candidates = searchPages(query, SEED_ARTIST_PAGES, PER_ARTIST_LIMIT)
                .asCandidates(CandidateSource.RELATED_ARTIST, query)
            RecommendationRanker.rank(
                candidates = candidates,
                profile = profile,
                limit = limit * 2,
                weights = RecommendationWeights(
                    musicClassificationThreshold = QUEUE_MUSIC_FLOOR,
                    currentArtist = QUEUE_CURRENT_ARTIST,
                    maxPerArtist = limit * 2,
                    currentArtistRun = limit * 2,
                ),
                includeHeard = true,
                excludeTrackIds = setOf(seed.id),
                excludeNormalizedIds = identity.aliasTrackIds + identity.baseAliasIds,
                context = QueueContext.of(seed),
            ).keep(limit) { isByArtist(it, identity) }
        }

    /**
     * Whether [track] is by the seed's artist: a shared artist read from the titles, or, when the
     * title names none, the same uploading channel ("Tulus" and "Tulus - Topic" alike).
     */
    private fun isByArtist(track: Track, seed: TrackIdentity): Boolean {
        val other = TrackMetadata.of(track)
        if (other.artists.any { it in seed.artists }) return true
        if (other.artists.isNotEmpty()) return false
        val channel = other.uploader?.let(::channelKey) ?: return false
        return channel in seed.artists || channel == seed.uploader?.let(::channelKey)
    }

    private fun channelKey(name: String): String =
        name.lowercase().removeSuffix(" - topic").removeSuffix("vevo").trim()

    /** The first [limit] tracks that pass [predicate], with their explanations kept alongside. */
    private fun RankedRecommendations.keep(limit: Int, predicate: (Track) -> Boolean): RankedRecommendations {
        val kept = tracks.filter(predicate).take(limit)
        val ids = kept.map { it.id }.toSet()
        return RankedRecommendations(kept, explanations.filter { it.trackId in ids })
    }

    /**
     * The shared implementation behind both seeded surfaces.
     *
     * The seed leads — its related tracks and its artist are asked for directly — and the standing
     * taste pool is folded in underneath, so a queue is never only "YouTube related videos". The
     * seed's own song identity is excluded, which is what stops four uploads of the same track
     * queueing up behind it.
     */
    private suspend fun seeded(
        seed: Track,
        limit: Int,
        surface: RecommendationSurface,
    ): RankedRecommendations = withContext(ioDispatcher) {
            // The seed is session context by definition. Reading it from the player instead would
            // race the call that started it, and the queue built at that moment would not know what
            // it was being built for.
            val profile = profileNow(nowPlaying = seed)
            val identity = TrackMetadata.of(seed)
            val candidates = coroutineScope {
                val related = async { relatedTo(seed.id) }
                val byArtist = identity.artists.map { artist ->
                    // Deeper than Home's single page. Measured on a device: one page of eight
                    // results for the current artist collapsed to three or four distinct songs
                    // once the duplicate uploads, the compilations and the seed itself were
                    // removed — which is what limited the contextual head of the queue, not the
                    // ranking.
                    async {
                        searchPages(artist, SEED_ARTIST_PAGES, PER_ARTIST_LIMIT)
                            .asCandidates(CandidateSource.RELATED_ARTIST, artist)
                    }
                }
                val standing = async { pool(profile) }
                (listOf(related) + byArtist).flatMap { it.await() } + standing.await()
            }
            val weights = weightsFor(surface)
            val context = QueueContext.of(seed)

            // Measured before ranking, so the numbers describe what the ranker was given rather
            // than what it chose. "48 candidates" says nothing about how many distinct songs by the
            // current artist were actually available.
            val report = CandidatePoolDiagnostics.analyse(
                candidates = candidates,
                context = context,
                musicFloor = weights.musicClassificationThreshold,
                excludeNormalizedIds = identity.aliasTrackIds + identity.baseAliasIds,
                excludeTrackIds = setOf(seed.id),
            )

            val ranked = RecommendationRanker.rank(
                candidates = candidates,
                profile = profile,
                limit = limit,
                weights = weights,
                // A queue may revisit something the listener knows; a discovery row may not.
                includeHeard = surface == RecommendationSurface.QUEUE,
                // Never recommend the thing that is already playing…
                excludeTrackIds = setOf(seed.id),
                // …nor any other upload of the same song, nor a live or acoustic take of it.
                excludeNormalizedIds = identity.aliasTrackIds + identity.baseAliasIds,
                // What is playing is the question the queue is answering.
                context = context,
            )
            if (surface == RecommendationSurface.QUEUE) {
                _lastQueueExplanations.value = ranked.explanations
            }
            HakaiLog.info(LogArea.SEARCH) {
                "$surface seed=${seed.id} artists=${identity.artists} " +
                    "normalized=${identity.normalizedTrackId} ranked=${ranked.tracks.size} " +
                    report.summary()
            }
            HakaiLog.info(LogArea.SEARCH) { "$surface sources: " + report.perSource() }
            if (surface == RecommendationSurface.QUEUE) {
                ranked.explanations.forEachIndexed { index, explanation ->
                    HakaiLog.info(LogArea.SEARCH) { "Q " + explanation.debugLine(index + 1) }
                }
            }
            ranked
        }

    /**
     * Surface strictness, in one place.
     *
     * Everything shares the engine; only these parameters differ. A queue plays without being
     * chosen, so it is the strictest — it holds non-music to a higher bar and spreads one artist out
     * rather than stacking them.
     */
    private fun weightsFor(surface: RecommendationSurface): RecommendationWeights = when (surface) {
        // A queue answers "what follows this song", so the current track leads and the long view
        // steps back. Home is the opposite question and keeps its defaults.
        RecommendationSurface.QUEUE -> RecommendationWeights(
            recentArtist = QUEUE_RECENT_ARTIST,
            longTermArtist = QUEUE_LONG_TERM_ARTIST,
            musicClassificationThreshold = QUEUE_MUSIC_FLOOR,
            sameArtistQueuePenalty = QUEUE_SAME_ARTIST_PENALTY,
            maxPerArtist = QUEUE_MAX_PER_ARTIST,
            currentArtist = QUEUE_CURRENT_ARTIST,
            currentTrackSimilarity = QUEUE_CURRENT_SIMILARITY,
            unrelatedContextPenalty = QUEUE_UNRELATED_PENALTY,
            queueContextWindow = QUEUE_CONTEXT_WINDOW,
            queueContextFade = QUEUE_CONTEXT_FADE,
            queueContextTail = QUEUE_CONTEXT_TAIL,
            currentArtistRun = QUEUE_CURRENT_ARTIST_RUN,
        )

        // The same idea, gentler: a row on Home is browsed rather than played unasked.
        RecommendationSurface.YOU_MIGHT_ALSO_LIKE -> RecommendationWeights(
            musicClassificationThreshold = QUEUE_MUSIC_FLOOR,
            currentArtist = ALSO_LIKE_CURRENT_ARTIST,
            currentTrackSimilarity = QUEUE_CURRENT_SIMILARITY,
            unrelatedContextPenalty = ALSO_LIKE_UNRELATED_PENALTY,
            queueContextWindow = ALSO_LIKE_CONTEXT_WINDOW,
            queueContextFade = ALSO_LIKE_CONTEXT_FADE,
            currentArtistRun = ALSO_LIKE_CURRENT_ARTIST_RUN,
        )

        RecommendationSurface.TOP_DAILY, RecommendationSurface.CURATED -> RecommendationWeights(
            musicClassificationThreshold = HOME_MUSIC_FLOOR,
        )
    }

    private fun compose(
        inputs: TasteInputs,
        profile: TasteProfile,
        pool: List<Candidate>,
        topDailyLimit: Int,
        curatedLimit: Int,
    ): Recommendations {
        if (!profile.isPersonal) {
            // Not enough listening to call anything personal. The row is still filled, but the
            // caller is told it is not this listener's own ranking. Rejections still apply.
            return Recommendations(
                topDaily = pool.map { it.track }
                    .distinctBy { it.id }
                    .filterNot { profile.isRejected(it.id) }
                    // Songs only: "popular music this week" also finds hour-long playlist uploads.
                    .filter { ContentClassifier.classify(it).type.isMusic }
                    .take(topDailyLimit),
                curated = emptyList(),
                personalized = false,
            )
        }

        // The familiar half: what this device has actually played, ranked by the existing rules.
        val familiar = TopDailyRanker.rank(
            events = inputs.listening.map { it.event },
            tracks = inputs.listening.associate { it.track.id to it.track },
            nowMillis = clock.nowMillis(),
            limit = topDailyLimit,
        ).map { Candidate(it, setOf(CandidateSource.LIBRARY)) }

        val topDaily = RecommendationRanker.rank(
            candidates = pool + familiar,
            profile = profile,
            limit = topDailyLimit,
            weights = weightsFor(RecommendationSurface.TOP_DAILY),
            includeHeard = true,
        )
        val curated = RecommendationRanker.rank(
            candidates = pool,
            profile = profile,
            limit = curatedLimit,
            weights = weightsFor(RecommendationSurface.CURATED),
            includeHeard = false,
        )

        HakaiLog.info(LogArea.SEARCH) {
            "recommendations: pool=${pool.size} familiar=${familiar.size} " +
                "topDaily=${topDaily.tracks.size} curated=${curated.tracks.size} " +
                "artists=${profile.seedArtists(SEED_LOG_COUNT)} " +
                "session=${profile.sessionArtistAffinity.keys.take(SEED_LOG_COUNT)} " +
                "language=${profile.seedLanguage()}"
        }

        return Recommendations(
            topDaily = topDaily.tracks,
            curated = curated.tracks,
            personalized = true,
            explanations = topDaily.explanations + curated.explanations,
        )
    }

    /** A one-off profile build for the callers that are not driven by the flow. */
    private suspend fun profileNow(nowPlaying: Track? = null): TasteProfile {
        val listening = libraryRepository
            .observeListeningLog(clock.nowMillis() - PROFILE_WINDOW_MS)
            .firstOrEmpty()
        val favorites = libraryRepository.observeFavorites().firstOrEmpty()
        val playlistTracks = libraryRepository.observeAllPlaylistTracks().firstOrEmpty()
        val rejections = feedbackRepository.observeNotInterested().firstOrEmpty()
        return TasteProfileBuilder.build(
            TasteInputs(
                listening = listening,
                favorites = favorites,
                playlistTracks = playlistTracks,
                rejections = rejections,
                sessionStartedAtMillis = sessionStartedAt,
                nowPlaying = nowPlaying ?: playbackController.state.value.track,
            ),
            clock.nowMillis(),
        )
    }

    /**
     * The candidate pool for a profile, fetched once per set of questions.
     *
     * Reusing the pool across profile updates is what keeps Home responsive without turning every
     * finished track into a round of searches; reusing it across *launches* is what stops a cold
     * start staring at a spinner. Age is not judged here — a caller that can afford to wait for a
     * refresh asks for one itself.
     */
    private suspend fun pool(profile: TasteProfile): List<Candidate> {
        val signature = profile.signature()
        return storedPool(signature)?.candidates ?: refreshPool(profile, signature)
    }

    /**
     * The pool without asking the catalogue anything: this process's own, or the one the last
     * process left behind. Null when neither answers the questions [signature] describes.
     */
    private suspend fun storedPool(signature: String): CandidatePoolStore.StoredPool? =
        poolLock.withLock {
            if (signature == cachedSignature) {
                return CandidatePoolStore.StoredPool(cachedPool, cachedPoolIsStale)
            }
            val stored = poolStore.load(signature) ?: return null
            cachedSignature = signature
            cachedPool = stored.candidates
            cachedPoolIsStale = stored.stale
            stored
        }

    /** Goes to the catalogue, and keeps what comes back for the next launch. */
    private suspend fun refreshPool(profile: TasteProfile, signature: String): List<Candidate> =
        poolLock.withLock {
            val fetched = fetchCandidates(profile)
            // A pool that came back empty — offline, or every request failed — must not be kept as
            // if it were the answer, or Home would stay empty until the seeds happened to change.
            if (fetched.isNotEmpty()) {
                cachedSignature = signature
                cachedPool = fetched
                cachedPoolIsStale = false
                poolStore.save(signature, fetched)
            }
            fetched
        }

    private fun List<Candidate>.trackIds(): List<String> = map { it.track.id }

    /**
     * Several independent strategies, run in parallel, each allowed to fail on its own.
     *
     * Related tracks are the strongest of these because they need no metadata at all — the
     * catalogue is asked what goes with a video id, which works even for the many uploads whose
     * titles yield no artist.
     */
    private suspend fun fetchCandidates(profile: TasteProfile): List<Candidate> = coroutineScope {
        if (!profile.isPersonal) {
            return@coroutineScope search(FALLBACK_QUERY, FALLBACK_LIMIT)
                .asCandidates(CandidateSource.FALLBACK, FALLBACK_QUERY)
        }

        val relatedRequests = profile.seedTrackIds.take(RELATED_SEED_COUNT).map { trackId ->
            async { relatedTo(trackId) }
        }
        val artistRequests = profile.seedArtists(ARTIST_SEED_COUNT).map { artist ->
            async { search(artist, PER_ARTIST_LIMIT).asCandidates(CandidateSource.RELATED_ARTIST, artist) }
        }
        val styleRequests = profile.seedStyles(STYLE_SEED_COUNT).map { style ->
            val query = StyleTags.searchQuery(style)
            async { search(query, PER_STYLE_LIMIT).asCandidates(CandidateSource.GENRE, style) }
        }
        val languageRequest = profile.seedLanguage()?.searchQuery()?.let { query ->
            async { search(query, PER_LANGUAGE_LIMIT).asCandidates(CandidateSource.LANGUAGE, query) }
        }

        val candidates = (relatedRequests + artistRequests + styleRequests + listOfNotNull(languageRequest))
            .flatMap { it.await() }

        HakaiLog.info(LogArea.SEARCH) {
            "candidate pool: ${candidates.size} raw from " +
                "${relatedRequests.size} related, ${artistRequests.size} artist, " +
                "${styleRequests.size} style, ${if (languageRequest != null) 1 else 0} language"
        }
        candidates
    }

    private suspend fun relatedTo(trackId: String): List<Candidate> =
        orEmpty { catalogRepository.getRelated(trackId, null).tracks() }
            .take(PER_SEED_LIMIT)
            .asCandidates(CandidateSource.RELATED_TRACK, trackId)

    private suspend fun search(query: String, limit: Int): List<Track> =
        orEmpty { catalogRepository.search(query, null, SearchFilter.TRACKS).tracks() }.take(limit)

    /**
     * Several pages of one search, following the source's own continuation.
     *
     * Used for the artist that is playing and nowhere else. A single page is plenty when the
     * question is "what does this listener like"; it is not enough when the question is "what else
     * did this artist record", because most of a page is duplicate uploads of songs already seen.
     * Paging stops early when the source runs out.
     */
    private suspend fun searchPages(query: String, pages: Int, perPage: Int): List<Track> {
        val collected = mutableListOf<Track>()
        var continuation: String? = null
        repeat(pages) {
            val page = try {
                withTimeoutOrNull(LOOKUP_BUDGET_MS) {
                    catalogRepository.search(query, continuation, SearchFilter.TRACKS)
                } ?: return collected
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                HakaiLog.warn(LogArea.SEARCH, "artist page lookup failed", failure)
                return collected
            }
            collected += page.tracks().take(perPage)
            continuation = page.continuation ?: return collected
        }
        return collected
    }

    private fun List<Track>.asCandidates(source: CandidateSource, seed: String): List<Candidate> =
        map { Candidate(track = it, sources = setOf(source), seeds = setOf(seed)) }

    /**
     * A language query, not an artist relationship: the script a listener's music is written in is
     * turned into the plainest possible search for music in that language.
     */
    private fun LanguageSignal.searchQuery(): String? = when (this) {
        LanguageSignal.JAPANESE -> "japanese music"
        LanguageSignal.KOREAN -> "korean music"
        LanguageSignal.CHINESE -> "chinese music"
        LanguageSignal.CYRILLIC -> "russian music"
        LanguageSignal.ARABIC -> "arabic music"
        LanguageSignal.THAI -> "thai music"
        LanguageSignal.DEVANAGARI -> "hindi music"
        // Latin script says nothing about a language, so it is not turned into a query.
        LanguageSignal.LATIN -> null
    }

    /**
     * One failed lookup is not a failed pool: the others still have something to contribute, and a
     * shorter list of candidates is a better answer than no recommendations at all. Cancellation is
     * not a failure and is rethrown, so a superseded refresh actually stops.
     */
    private suspend fun orEmpty(block: suspend () -> List<Track>): List<Track> = try {
        // A budget, not a timeout: the retry policy alone lets one unlucky lookup run for the best
        // part of a minute, and Home cannot show anything until the fan-out is done. Whatever the
        // other strategies found is a better answer than a spinner.
        withTimeoutOrNull(LOOKUP_BUDGET_MS) { block() } ?: emptyList<Track>().also {
            HakaiLog.warn(LogArea.SEARCH, "candidate lookup exceeded its budget")
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        HakaiLog.warn(LogArea.SEARCH, "candidate lookup failed", failure)
        emptyList()
    }

    private fun SearchPage.tracks(): List<Track> =
        results.filterIsInstance<SearchResult.TrackResult>().map { it.track }

    /**
     * What the pool depends on: the questions worth asking the catalogue. The affinity numbers move
     * on every play, but the seeds usually do not.
     */
    private fun TasteProfile.signature(): String = buildList {
        addAll(seedArtists(ARTIST_SEED_COUNT))
        addAll(seedTrackIds.take(RELATED_SEED_COUNT))
        addAll(seedStyles(STYLE_SEED_COUNT))
        add(seedLanguage()?.name.orEmpty())
        add(isPersonal.toString())
        // A new rejection is worth going back for: the pool it came from is now known to contain
        // something unwanted.
        add(rejectedTracks.size.toString())
    }.joinToString("|")

    private suspend fun <T> Flow<List<T>>.firstOrEmpty(): List<T> = first()

    private companion object {
        /** Two ranking windows, matching what the log is kept for. */
        val PROFILE_WINDOW_MS = TopDailyRanker.WINDOW_MS * 2

        const val ARTIST_SEED_COUNT = 3
        const val RELATED_SEED_COUNT = 4
        const val STYLE_SEED_COUNT = 2
        const val PER_ARTIST_LIMIT = 8

        /** Pages of the current artist to pull for a queue. Home still uses one. */
        const val SEED_ARTIST_PAGES = 3
        const val PER_SEED_LIMIT = 12
        const val PER_STYLE_LIMIT = 8
        const val PER_LANGUAGE_LIMIT = 8
        const val SEARCH_HISTORY_LIMIT = 20

        /**
         * How long any one catalogue lookup may hold up the pool around it. Sized well above a
         * healthy response, and well below what three retries against a stalled connection would
         * otherwise cost.
         */
        const val LOOKUP_BUDGET_MS = 8_000L
        const val SEED_LOG_COUNT = 3

        /** Honest fallback for a device with no listening yet — and labelled as such by the caller. */
        const val FALLBACK_QUERY = "popular music this week"
        const val FALLBACK_LIMIT = 25

        /** Home can show an uncertain candidate; a queue that plays it unasked should not. */
        const val HOME_MUSIC_FLOOR = 0.35
        const val QUEUE_MUSIC_FLOOR = 0.5
        const val QUEUE_SAME_ARTIST_PENALTY = 0.25

        /**
         * The queue's shape, all in one place.
         *
         * `currentArtist` is deliberately the largest weight in the model: for the opening
         * positions, "another track by whoever is playing" is the most likely right answer. It
         * fades from full strength at position 6 to a quarter by position 12, which is what turns
         * a contextual head into a broadly personalised tail.
         */
        const val QUEUE_CURRENT_ARTIST = 6.0
        const val QUEUE_CURRENT_SIMILARITY = 1.5

        /**
         * What a candidate with no tie at all to the playing track pays at the head of a queue.
         *
         * Sized against a measured queue rather than picked: an unrelated long-term favourite came
         * out roughly 1.2 behind a relevant candidate, close enough that a slightly stronger taste
         * score put it ahead. Two points opens that to about three and leaves the fade to restore
         * it — a quarter of this by the tail — where breadth is wanted.
         */
        const val QUEUE_UNRELATED_PENALTY = 2.0

        /** Gentler on Home, where the row is browsed rather than played unasked. */
        const val ALSO_LIKE_UNRELATED_PENALTY = 0.8
        const val QUEUE_CONTEXT_WINDOW = 6
        const val QUEUE_CONTEXT_FADE = 12
        const val QUEUE_CONTEXT_TAIL = 0.25

        /** Same-artist runs are the point of a queue; the cap starts after this many. */
        const val QUEUE_CURRENT_ARTIST_RUN = 5
        const val QUEUE_MAX_PER_ARTIST = 6

        /** The long view steps back while a queue is being built around one track. */
        const val QUEUE_RECENT_ARTIST = 1.2
        const val QUEUE_LONG_TERM_ARTIST = 0.5

        const val ALSO_LIKE_CURRENT_ARTIST = 2.5
        const val ALSO_LIKE_CONTEXT_WINDOW = 3
        const val ALSO_LIKE_CONTEXT_FADE = 8
        const val ALSO_LIKE_CURRENT_ARTIST_RUN = 2
    }
}
