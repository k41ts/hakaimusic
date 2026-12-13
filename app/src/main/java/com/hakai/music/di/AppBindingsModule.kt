package com.hakai.music.di

import androidx.media3.common.util.UnstableApi
import com.hakai.music.data.auth.FirebaseAuthRepository
import com.hakai.music.data.repository.DefaultCatalogRepository
import com.hakai.music.data.repository.DefaultLyricsRepository
import com.hakai.music.data.repository.DefaultRecommendationRepository
import com.hakai.music.data.repository.RoomLibraryRepository
import com.hakai.music.data.repository.RoomRecommendationFeedbackRepository
import com.hakai.music.data.sync.DefaultCloudSyncRepository
import com.hakai.music.data.repository.WorkManagerDownloadRepository
import com.hakai.music.domain.repository.AuthRepository
import com.hakai.music.domain.repository.CatalogRepository
import com.hakai.music.domain.repository.CloudSyncRepository
import com.hakai.music.domain.repository.DownloadRepository
import com.hakai.music.domain.repository.LibraryRepository
import com.hakai.music.domain.repository.LyricsRepository
import com.hakai.music.domain.repository.PlaybackController
import com.hakai.music.domain.repository.RecommendationFeedbackRepository
import com.hakai.music.domain.repository.RecommendationRepository
import com.hakai.music.playback.MediaControllerPlaybackController
import com.hakai.music.source.api.MediaSource
import com.hakai.music.source.api.StreamResolver
import com.hakai.music.source.lyrics.LrcLibProvider
import com.hakai.music.source.lyrics.LyricsProvider
import com.hakai.music.source.youtube.DirectStreamResolver
import com.hakai.music.source.youtube.FallbackStreamResolver
import com.hakai.music.source.youtube.OfflineFirstStreamResolver
import com.hakai.music.source.youtube.WebViewStreamResolver
import com.hakai.music.source.youtube.YoutubeMediaSource
import dagger.Binds
import dagger.Module
import dagger.multibindings.IntoSet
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
    abstract fun bindStreamResolver(impl: OfflineFirstStreamResolver): StreamResolver

    @Binds
    @Singleton
    abstract fun bindLyricsRepository(impl: DefaultLyricsRepository): LyricsRepository

    /**
     * Providers are a set, so a second one is added by adding a binding — no other file changes.
     */
    @Binds
    @IntoSet
    abstract fun bindLrcLibProvider(impl: LrcLibProvider): LyricsProvider

    @Binds
    @Singleton
    @DirectResolver
    abstract fun bindDirectResolver(impl: DirectStreamResolver): StreamResolver

    @Binds
    @Singleton
    @PageResolver
    abstract fun bindPageResolver(impl: WebViewStreamResolver): StreamResolver

    @Binds
    @Singleton
    @NetworkResolver
    abstract fun bindNetworkResolver(impl: FallbackStreamResolver): StreamResolver

    @Binds
    @Singleton
    abstract fun bindCatalogRepository(impl: DefaultCatalogRepository): CatalogRepository

    @Binds
    @Singleton
    abstract fun bindLibraryRepository(impl: RoomLibraryRepository): LibraryRepository

    @Binds
    @Singleton
    abstract fun bindRecommendationFeedbackRepository(
        impl: RoomRecommendationFeedbackRepository,
    ): RecommendationFeedbackRepository

    @Binds
    @Singleton
    abstract fun bindRecommendationRepository(
        impl: DefaultRecommendationRepository,
    ): RecommendationRepository

    @Binds
    @Singleton
    abstract fun bindDownloadRepository(impl: WorkManagerDownloadRepository): DownloadRepository

    @Binds
    @Singleton
    abstract fun bindPlaybackController(impl: MediaControllerPlaybackController): PlaybackController

    @Binds
    @Singleton
    abstract fun bindAuthRepository(impl: FirebaseAuthRepository): AuthRepository

    @Binds
    @Singleton
    abstract fun bindCloudSyncRepository(impl: DefaultCloudSyncRepository): CloudSyncRepository
}
