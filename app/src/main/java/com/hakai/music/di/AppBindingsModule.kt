package com.hakai.music.di

import androidx.media3.common.util.UnstableApi
import com.hakai.music.data.repository.DefaultCatalogRepository
import com.hakai.music.data.repository.RoomLibraryRepository
import com.hakai.music.data.repository.WorkManagerDownloadRepository
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.domain.repository.DownloadRepository
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.domain.repository.PlaybackController
import com.hakai.music.playback.MediaControllerPlaybackController
import com.hakai.music.source.api.MediaSource
import com.hakai.music.source.api.StreamResolver
import com.hakai.music.source.youtube.WebViewStreamResolver
import com.hakai.music.source.youtube.YoutubeMediaSource
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Production bindings. `FakeMediaSource` is deliberately absent here — it exists for tests and local
 * UI work only, and must never stand in for a missing production implementation.
 */
@UnstableApi
@Module
@InstallIn(SingletonComponent::class)
abstract class AppBindingsModule {

    @Binds
    @Singleton
    abstract fun bindMediaSource(impl: YoutubeMediaSource): MediaSource

    @Binds
    @Singleton
    abstract fun bindStreamResolver(impl: WebViewStreamResolver): StreamResolver

    @Binds
    @Singleton
    abstract fun bindCatalogRepository(impl: DefaultCatalogRepository): CatalogRepository

    @Binds
    @Singleton
    abstract fun bindLibraryRepository(impl: RoomLibraryRepository): LibraryRepository

    @Binds
    @Singleton
    abstract fun bindDownloadRepository(impl: WorkManagerDownloadRepository): DownloadRepository

    @Binds
    @Singleton
    abstract fun bindPlaybackController(impl: MediaControllerPlaybackController): PlaybackController
}
