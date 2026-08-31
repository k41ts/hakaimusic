package com.hakai.music.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.hakai.music.data.local.dao.DownloadDao
import com.hakai.music.data.local.dao.FavoriteDao
import com.hakai.music.data.local.dao.HistoryDao
import com.hakai.music.data.local.dao.ListeningEventDao
import com.hakai.music.data.local.dao.PlaylistDao
import com.hakai.music.data.local.dao.QueueDao
import com.hakai.music.data.local.dao.SearchHistoryDao
import com.hakai.music.data.local.dao.SettingDao
import com.hakai.music.data.local.dao.TrackDao
import com.hakai.music.data.local.entity.DownloadEntity
import com.hakai.music.data.local.entity.FavoriteEntity
import com.hakai.music.data.local.entity.HistoryEntity
import com.hakai.music.data.local.entity.ListeningEventEntity
import com.hakai.music.data.local.entity.PlaylistEntity
import com.hakai.music.data.local.entity.PlaylistTrackEntity
import com.hakai.music.data.local.entity.QueueEntity
import com.hakai.music.data.local.entity.SearchHistoryEntity
import com.hakai.music.data.local.entity.SettingEntity
import com.hakai.music.data.local.entity.TrackEntity

@Database(
    entities = [
        TrackEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class,
        FavoriteEntity::class,
        HistoryEntity::class,
        ListeningEventEntity::class,
        QueueEntity::class,
        SearchHistoryEntity::class,
        DownloadEntity::class,
        SettingEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class HakaiDatabase : RoomDatabase() {

    abstract fun trackDao(): TrackDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun historyDao(): HistoryDao
    abstract fun listeningEventDao(): ListeningEventDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun queueDao(): QueueDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun downloadDao(): DownloadDao
    abstract fun settingDao(): SettingDao

    companion object {
        const val NAME = "hakai.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `search_history` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`query` TEXT NOT NULL, " +
                        "`searchedAt` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_search_history_searchedAt` " +
                        "ON `search_history` (`searchedAt`)",
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `listening_events` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`trackId` TEXT NOT NULL, " +
                        "`startedAt` INTEGER NOT NULL, " +
                        "`playDurationMs` INTEGER NOT NULL, " +
                        "`completed` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`trackId`) REFERENCES `tracks`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_listening_events_trackId` " +
                        "ON `listening_events` (`trackId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_listening_events_startedAt` " +
                        "ON `listening_events` (`startedAt`)",
                )
            }
        }
    }
}
