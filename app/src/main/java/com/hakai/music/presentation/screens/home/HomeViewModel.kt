package com.hakai.music.presentation.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hakai.music.core.error.AppException
import com.hakai.music.core.error.toAppError
import com.hakai.music.domain.model.HistoryEntry
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchResult
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.recommendation.ContentClassifier
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.domain.repository.PlaybackController
import com.hakai.music.domain.repository.RecommendationRepository
import com.hakai.music.domain.repository.Recommendations
import com.hakai.music.presentation.UiState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The context row: what to listen to after the track in hand. */
data class AlsoLike(val seedTitle: String, val tracks: List<Track>)

data class HomeContent(
    /** The main row: personally ranked, or generally popular when there is nothing to rank. */
    val topDaily: List<Track>,
    /** Discovery only — nothing here has been played on this device. Empty until personalised. */
    val curated: List<Track>,
    val recent: List<HistoryEntry>,
    /**
     * Whether [topDaily] was shaped by this device's own listening rather than by generic
     * discovery. The header follows it, so a new user is never shown someone else's popularity as
     * if it were their own taste.
     */
    val personalized: Boolean = false,
)

/** Home mood chips. Everything but [TOP_DAILY] maps onto a search; Top Daily is ranked locally. */
enum class HomeMood(val label: String, val query: String) {
    /** Served by the recommendation engine; [query] is unused for this one. */
    TOP_DAILY("Top Daily", "music"),
    NEW_RELEASE("New Release", "new music this week"),
    TRENDING("Trending", "trending music"),
    TOP("Top", "top songs"),
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val recommendationRepository: RecommendationRepository,
    libraryRepository: LibraryRepository,
    playbackController: PlaybackController,
) : ViewModel() {

    private val _mood = MutableStateFlow(HomeMood.TOP_DAILY)
    val mood: StateFlow<HomeMood> = _mood.asStateFlow()

    private val retries = MutableStateFlow(0)

    val playlists: StateFlow<List<Playlist>> = libraryRepository.observePlaylists().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = emptyList(),
    )

    private val history = libraryRepository.observeHistory(RECENT_LIMIT)

    /**
     * The seed for the context row: what is playing, or failing that the last thing played. Only
     * the id is watched, so the row is not rebuilt on every position tick.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val alsoLike: StateFlow<AlsoLike?> = combine(
        playbackController.state.map { it.track }.distinctUntilChanged { a, b -> a?.id == b?.id },
        history,
    ) { playing, recent -> playing ?: recent.firstOrNull()?.track }
        .distinctUntilChanged { a, b -> a?.id == b?.id }
        .flatMapLatest { seed ->
            if (seed == null) {
                flowOf<AlsoLike?>(null)
            } else {
                flow<AlsoLike?> {
                    emit(null)
                    val ranked = recommendationRepository.youMightAlsoLike(seed, ALSO_LIKE_LIMIT)
                    emit(ranked.tracks.takeIf { it.isNotEmpty() }?.let { AlsoLike(seed.title, it) })
                }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = null,
        )

    /**
     * The engine's own output. It re-emits whenever listening moves, which is what makes Top Daily
     * and Curated change while the app is open rather than at the next launch.
     */
    private val recommendations: Flow<Recommendations> =
        recommendationRepository.observeRecommendations(TOP_DAILY_LIMIT, CURATED_LIMIT)

    /**
     * What Home shows for the mood in hand: the recommendation engine for Top Daily, a plain
     * search for the other chips.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val moodContent: Flow<UiState<Recommendations>> =
        combine(_mood, retries) { mood, _ -> mood }
            .flatMapLatest { mood ->
                if (mood == HomeMood.TOP_DAILY) {
                    recommendations.map { UiState.Content(it) }
                } else {
                    flow {
                        emit(UiState.Loading)
                        emit(fetchMood(mood))
                    }
                }
            }

    /**
     * Composed rather than assigned from several places: the recommendations and the history each
     * arrive on their own schedule, and letting them both write one mutable state meant whichever
     * landed last won.
     */
    val state: StateFlow<UiState<HomeContent>> =
        combine(moodContent, history) { content, recent -> compose(content, recent) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading,
            )

    fun selectMood(mood: HomeMood) {
        _mood.value = mood
    }

    fun retry() {
        retries.value += 1
    }

    private fun compose(
        content: UiState<Recommendations>,
        recent: List<HistoryEntry>,
    ): UiState<HomeContent> = when (content) {
        is UiState.Content -> {
            val value = content.value
            if (value.topDaily.isEmpty()) {
                UiState.Empty
            } else {
                UiState.Content(
                    HomeContent(
                        topDaily = value.topDaily,
                        curated = value.curated,
                        recent = recent,
                        personalized = value.personalized,
                    ),
                )
            }
        }

        is UiState.Failed -> content
        UiState.Offline -> UiState.Offline
        UiState.Loading -> UiState.Loading
        UiState.Empty -> UiState.Empty
    }

    private suspend fun fetchMood(mood: HomeMood): UiState<Recommendations> = try {
        val tracks = catalogRepository.search(mood.query, null, SearchFilter.TRACKS)
            .results
            .filterIsInstance<SearchResult.TrackResult>()
            .map { it.track }
            // Songs, as Spotify would show: "trending music" also finds hour-long compilations,
            // reactions and talk, which the classifier knows are not songs.
            .filter { ContentClassifier.classify(it).type.isMusic }
            .take(TOP_DAILY_LIMIT)
        if (tracks.isEmpty()) {
            UiState.Empty
        } else {
            // A mood chip is a search, not a ranking: it is never presented as personal.
            UiState.Content(Recommendations(tracks, emptyList(), personalized = false))
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (throwable: Throwable) {
        UiState.Failed((throwable as? AppException)?.error ?: throwable.toAppError())
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val RECENT_LIMIT = 20
        const val TOP_DAILY_LIMIT = 25
        const val CURATED_LIMIT = 12
        const val ALSO_LIKE_LIMIT = 10
    }
}
