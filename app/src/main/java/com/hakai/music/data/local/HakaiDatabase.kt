package com.hakai.music.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.hakai.music.data.local.dao.DownloadDao
import com.hakai.music.data.local.dao.FavoriteDao
import com.hakai.music.data.local.dao.HistoryDao
import com.hakai.music.data.local.dao.PlaylistDao
import com.hakai.music.data.local.dao.QueueDao
import com.hakai.music.data.local.dao.SettingDao
import com.hakai.music.data.local.dao.TrackDao
import com.hakai.music.data.local.entity.DownloadEntity
import com.hakai.music.data.local.entity.FavoriteEntity
import com.hakai.music.data.local.entity.HistoryEntity
import com.hakai.music.data.local.entity.PlaylistEntity
import com.hakai.music.data.local.entity.PlaylistTrackEntity
import com.hakai.music.data.local.entity.QueueEntity
import com.hakai.music.data.local.entity.SettingEntity
import com.hakai.music.data.local.entity.TrackEntity

@Database(
    entities = [
        TrackEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class,
        FavoriteEntity::class,
        HistoryEntity::class,
        QueueEntity::class,
        DownloadEntity::class,
        SettingEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class HakaiDatabase : RoomDatabase() {

    abstract fun trackDao(): TrackDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun historyDao(): HistoryDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun queueDao(): QueueDao
    abstract fun downloadDao(): DownloadDao
    abstract fun settingDao(): SettingDao

    companion object {
        const val NAME = "hakai.db"
    }
}
