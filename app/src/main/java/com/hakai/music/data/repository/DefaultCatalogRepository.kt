package com.hakai.music.data.repository

import com.hakai.music.core.error.AppException
import com.hakai.music.core.error.toAppError
import com.hakai.music.core.network.CircuitBreaker
import com.hakai.music.core.network.retrying
import com.hakai.music.core.util.Clock
import com.hakai.music.di.IoDispatcher
import com.hakai.music.domain.model.ArtistPage
import com.hakai.music.domain.model.Channel
import com.hakai.music.domain.model.ExplorePage
import com.hakai.music.domain.model.MoodPage
import com.hakai.music.domain.model.Playlist
import com.hakai.music.domain.model.SearchFilter
import com.hakai.music.domain.model.SearchPage
import com.hakai.music.domain.model.Track
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.source.api.MediaSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

@Singleton
class DefaultCatalogRepository @Inject constructor(
    private val mediaSource: MediaSource,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    clock: Clock,
) : CatalogRepository {

    private val breaker = CircuitBreaker(clock)

    override suspend fun search(query: String, continuation: String?, filter: SearchFilter): SearchPage =
        call { mediaSource.search(query, continuation, filter) }

    /**
     * Suggestions are typed against, so they skip the retry and the breaker: a slow or failed
     * lookup must never hold up the next keystroke, and an empty list is a fine answer.
     */
    override suspend fun suggestions(query: String): List<String> = withContext(ioDispatcher) {
        runCatching { mediaSource.suggestions(query) }.getOrDefault(emptyList())
    }

    override suspend fun getTrack(id: String): Track? = call { mediaSource.getTrack(id) }

    override suspend fun getPlaylist(id: String, continuation: String?): Playlist? =
        call { mediaSource.getPlaylist(id, continuation) }

    override suspend fun getChannel(id: String, continuation: String?): Channel? =
        call { mediaSource.getChannel(id, continuation) }

    override suspend fun getRelated(id: String, continuation: String?): SearchPage =
        call { mediaSource.getRelated(id, continuation) }

    override suspend fun getArtist(id: String): ArtistPage? = call { mediaSource.getArtist(id) }

    override suspend fun explore(): ExplorePage? = call { mediaSource.explore() }

    override suspend fun mood(params: String): MoodPage? = call { mediaSource.mood(params) }

    private val artistPhotos = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** A photo is a nicety: a failure is no photo, never an error, and a found one is kept. */
    override suspend fun artistPhoto(channelId: String?, name: String): String? {
        val key = channelId ?: "name:${name.lowercase()}"
        artistPhotos[key]?.let { return it }
        val found = try {
            withContext(ioDispatcher) { mediaSource.artistPhoto(channelId, name) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }
        if (found != null) artistPhotos[key] = found
        return found
    }

    /**
     * Every failure that leaves this repository is an [AppException], so callers map one type
     * instead of guessing what the source layer might throw.
     */
    private suspend fun <T> call(block: suspend () -> T): T = withContext(ioDispatcher) {
        try {
            breaker.guard { retrying { block() } }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            throw AppException(throwable.toAppError())
        }
    }
}
