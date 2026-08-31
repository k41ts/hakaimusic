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
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.domain.repository.LibraryRepository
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class HomeContent(
    val trending: List<Track>,
    val recent: List<HistoryEntry>,
    /**
     * Whether [trending] was shaped by this device's own listening rather than by generic
     * discovery. The header follows it, so a new user is never shown someone else's popularity as
     * if it were their own taste.
     */
    val personalized: Boolean = false,
)

/** Home mood chips. They map onto a search query because YouTube has no stable "home" for guests. */
enum class HomeMood(val label: String, val query: String) {
    /** Ranked locally from listening history; [query] is only the fallback for a new user. */
    TOP_DAILY("Top Daily", "music"),
    NEW_RELEASE("New Release", "new music this week"),
    TRENDING("Trending", "trending music"),
    TOP("Top", "top songs"),
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    libraryRepository: LibraryRepository,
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

    private val topDaily = libraryRepository.observeTopDaily(TOP_DAILY_LIMIT).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = emptyList(),
    )

    /**
     * The handful of artists worth widening Home with.
     *
     * Keyed on the artist names rather than on the ranking itself, so finishing one more track by
     * someone already listened to does not fire a fresh round of searches. The network side of
     * Home only moves when the user's taste actually moves.
     */
    private val recentArtists: Flow<List<String>> = topDaily
        .map { ranked ->
            ranked.mapNotNull { it.artist?.trim()?.takeIf(String::isNotEmpty) }
                .distinctBy { it.lowercase() }
                .take(ARTIST_SEED_COUNT)
        }
        .distinctUntilChanged()

    /**
     * What Home fetches from the network: either the mood's own query, or — for Top Daily once
     * there is a listening history — tracks by the artists that history is made of.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val discovery: Flow<UiState<List<Track>>> =
        combine(_mood, recentArtists, retries) { mood, artists, _ -> mood to artists }
            .flatMapLatest { (mood, artists) ->
                flow {
                    emit(UiState.Loading)
                    emit(fetchDiscovery(mood, artists))
                }
            }

    /**
     * Composed rather than assigned from several places: the ranking, the history and the network
     * result each arrive on their own schedule, and letting them all write one mutable state meant
     * whichever landed last won — which is how a personalised Home kept being overwritten by the
     * generic fetch it had already replaced.
     */
    val state: StateFlow<UiState<HomeContent>> =
        combine(discovery, topDaily, history, _mood) { discovered, ranked, recent, mood ->
            compose(discovered, ranked, recent, mood)
        }.stateIn(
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
        discovered: UiState<List<Track>>,
        ranked: List<Track>,
        recent: List<HistoryEntry>,
        mood: HomeMood,
    ): UiState<HomeContent> {
        val personalized = mood == HomeMood.TOP_DAILY && ranked.isNotEmpty()
        val discoveredTracks = (discovered as? UiState.Content)?.value.orEmpty()

        // What the user has actually been listening to leads, and artist-related discovery fills in
        // behind it. The ranking is already ordered, so this is a concatenation, not a second pass.
        val tracks = if (personalized) ranked + discoveredTracks else discoveredTracks
        val deduped = tracks.distinctBy { it.id }

        return when {
            deduped.isNotEmpty() -> UiState.Content(HomeContent(deduped, recent, personalized))
            // A failed fetch is only a failure when there was nothing local to show instead.
            discovered is UiState.Failed -> discovered
            discovered is UiState.Offline -> UiState.Offline
            discovered is UiState.Loading -> UiState.Loading
            else -> UiState.Empty
        }
    }

    private suspend fun fetchDiscovery(mood: HomeMood, artists: List<String>): UiState<List<Track>> =
        try {
            val tracks = if (mood == HomeMood.TOP_DAILY && artists.isNotEmpty()) {
                relatedToRecentArtists(artists)
            } else {
                searchTracks(mood.query, DISCOVERY_LIMIT)
            }
            if (tracks.isEmpty()) UiState.Empty else UiState.Content(tracks)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            UiState.Failed((throwable as? AppException)?.error ?: throwable.toAppError())
        }

    /**
     * One search per recent artist, interleaved so a single prolific artist cannot take the whole
     * row. If every search fails the caller sees an empty list and the local ranking still stands.
     */
    private suspend fun relatedToRecentArtists(artists: List<String>): List<Track> {
        val perArtist = artists.map { artist ->
            runCatching { searchTracks(artist, PER_ARTIST_LIMIT) }.getOrDefault(emptyList())
        }
        return (0 until PER_ARTIST_LIMIT)
            .flatMap { index -> perArtist.mapNotNull { it.getOrNull(index) } }
            .distinctBy { it.id }
    }

    private suspend fun searchTracks(query: String, limit: Int): List<Track> =
        catalogRepository.search(query, null, SearchFilter.TRACKS)
            .results
            .filterIsInstance<SearchResult.TrackResult>()
            .map { it.track }
            .take(limit)

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val RECENT_LIMIT = 20
        const val TOP_DAILY_LIMIT = 25
        const val ARTIST_SEED_COUNT = 3
        const val PER_ARTIST_LIMIT = 8
        const val DISCOVERY_LIMIT = 25
    }
}
