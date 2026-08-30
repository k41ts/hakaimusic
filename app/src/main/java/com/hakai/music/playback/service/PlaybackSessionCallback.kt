package com.hakai.music.playback.service

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.playback.toMediaItem
import com.hakai.music.playback.trackUri
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.CoroutineScope
import com.hakai.music.di.ApplicationScope

/**
 * Serves the browse tree consumed by Android Auto and by system media browsers, and re-attaches the
 * playback URI that [androidx.media3.session.MediaController] strips from items in transit.
 */
@UnstableApi
@Singleton
class PlaybackSessionCallback @Inject constructor(
    private val libraryRepository: LibraryRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) : MediaLibrarySession.Callback {

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> =
        Futures.immediateFuture(LibraryResult.ofItem(browsableNode(ROOT_ID, "HakaiMusic"), params))

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
        when (parentId) {
            ROOT_ID -> LibraryResult.ofItemList(
                ImmutableList.of(
                    browsableNode(FAVORITES_ID, "Favorites"),
                    browsableNode(HISTORY_ID, "History"),
                ),
                params,
            )

            FAVORITES_ID -> LibraryResult.ofItemList(
                ImmutableList.copyOf(libraryRepository.observeFavorites().first().map { it.toMediaItem() }),
                params,
            )

            HISTORY_ID -> LibraryResult.ofItemList(
                ImmutableList.copyOf(
                    libraryRepository.observeHistory(HISTORY_LIMIT).first().map { it.track.toMediaItem() },
                ),
                params,
            )

            else -> LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }
    }

    /**
     * Items arriving from a controller have no `localConfiguration`, so without this the player
     * would be handed a queue of URI-less items and refuse to start.
     */
    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
        mediaItems.map { item ->
            if (item.localConfiguration != null) {
                item
            } else {
                item.buildUpon().setUri(trackUri(item.mediaId)).build()
            }
        }.toMutableList(),
    )

    private fun browsableNode(id: String, title: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build(),
        )
        .build()

    private companion object {
        const val ROOT_ID = "hakai:root"
        const val FAVORITES_ID = "hakai:favorites"
        const val HISTORY_ID = "hakai:history"
        const val HISTORY_LIMIT = 100
    }
}
