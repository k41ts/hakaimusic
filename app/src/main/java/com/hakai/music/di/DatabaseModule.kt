package com.hakai.music.di

import android.content.Context
import androidx.room.Room
import com.hakai.music.data.local.HakaiDatabase
import com.hakai.music.data.local.dao.DownloadDao
import com.hakai.music.data.local.dao.FavoriteDao
import com.hakai.music.data.local.dao.HistoryDao
import com.hakai.music.data.local.dao.ListeningEventDao
import com.hakai.music.data.local.dao.PlaylistDao
import com.hakai.music.data.local.dao.QueueDao
import com.hakai.music.data.local.dao.SearchHistoryDao
import com.hakai.music.data.local.dao.SettingDao
import com.hakai.music.data.local.dao.TrackDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    /**
     * No destructive fallback: a schema mismatch must surface as a crash during development and
     * be answered with a real migration, never with silently wiping a user's library.
     */
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): HakaiDatabase =
        Room.databaseBuilder(context, HakaiDatabase::class.java, HakaiDatabase.NAME)
            .addMigrations(HakaiDatabase.MIGRATION_1_2, HakaiDatabase.MIGRATION_2_3)
            .build()

    @Provides fun provideTrackDao(db: HakaiDatabase): TrackDao = db.trackDao()

    @Provides fun provideFavoriteDao(db: HakaiDatabase): FavoriteDao = db.favoriteDao()

    @Provides fun provideHistoryDao(db: HakaiDatabase): HistoryDao = db.historyDao()

    @Provides fun provideListeningEventDao(db: HakaiDatabase): ListeningEventDao =
        db.listeningEventDao()

    @Provides fun providePlaylistDao(db: HakaiDatabase): PlaylistDao = db.playlistDao()

    @Provides fun provideQueueDao(db: HakaiDatabase): QueueDao = db.queueDao()

    @Provides fun provideSearchHistoryDao(db: HakaiDatabase): SearchHistoryDao = db.searchHistoryDao()

    @Provides fun provideDownloadDao(db: HakaiDatabase): DownloadDao = db.downloadDao()

    @Provides fun provideSettingDao(db: HakaiDatabase): SettingDao = db.settingDao()
}
