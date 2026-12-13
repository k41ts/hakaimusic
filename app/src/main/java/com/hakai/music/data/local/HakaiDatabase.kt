package com.hakai.music.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.hakai.music.data.local.dao.CandidatePoolDao
import com.hakai.music.data.local.dao.DeletionDao
import com.hakai.music.data.local.dao.DownloadDao
import com.hakai.music.data.local.dao.FavoriteDao
import com.hakai.music.data.local.dao.HistoryDao
import com.hakai.music.data.local.dao.ListeningEventDao
import com.hakai.music.data.local.dao.LyricsDao
import com.hakai.music.data.local.dao.NotInterestedDao
import com.hakai.music.data.local.dao.PlaylistDao
import com.hakai.music.data.local.dao.QueueDao
import com.hakai.music.data.local.dao.SearchHistoryDao
import com.hakai.music.data.local.dao.SettingDao
import com.hakai.music.data.local.dao.TrackDao
import com.hakai.music.data.local.entity.CandidatePoolEntity
import com.hakai.music.data.local.entity.DeletionEntity
import com.hakai.music.data.local.entity.DownloadEntity
import com.hakai.music.data.local.entity.FavoriteEntity
import com.hakai.music.data.local.entity.HistoryEntity
import com.hakai.music.data.local.entity.ListeningEventEntity
import com.hakai.music.data.local.entity.LyricsEntity
import com.hakai.music.data.local.entity.NotInterestedEntity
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
        LyricsEntity::class,
        NotInterestedEntity::class,
        DeletionEntity::class,
        QueueEntity::class,
        SearchHistoryEntity::class,
        DownloadEntity::class,
        SettingEntity::class,
        CandidatePoolEntity::class,
    ],
    version = 7,
    exportSchema = true,
)
abstract class HakaiDatabase : RoomDatabase() {

    abstract fun trackDao(): TrackDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun historyDao(): HistoryDao
    abstract fun listeningEventDao(): ListeningEventDao
    abstract fun lyricsDao(): LyricsDao
    abstract fun notInterestedDao(): NotInterestedDao
    abstract fun deletionDao(): DeletionDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun queueDao(): QueueDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun downloadDao(): DownloadDao
    abstract fun settingDao(): SettingDao

    abstract fun candidatePoolDao(): CandidatePoolDao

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


        /**
         * Adds negative recommendation feedback, and gives everything that can be synchronised the
         * two things a sync needs: a stable client-generated id and a marker for what has been
         * pushed. Existing listening events are backfilled with random ids rather than dropped —
         * they are the ranking's entire input, and an empty log would reset every recommendation.
         */
        /**
         * Makes "a track appears in a playlist at most once" an invariant the database enforces.
         *
         * It was only ever a convention, and adding the same track twice quietly produced duplicate
         * rows. Existing duplicates are collapsed onto their earliest position before the index is
         * created, so the upgrade cannot fail on data that predates the rule.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `candidate_pool` (" +
                        "`trackId` TEXT NOT NULL, " +
                        "`position` INTEGER NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`artist` TEXT, " +
                        "`channelId` TEXT, " +
                        "`thumbnailUrl` TEXT, " +
                        "`durationMs` INTEGER, " +
                        "`trackSource` TEXT NOT NULL, " +
                        "`sources` TEXT NOT NULL, " +
                        "`seeds` TEXT NOT NULL, " +
                        "PRIMARY KEY(`trackId`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_candidate_pool_position` " +
                        "ON `candidate_pool` (`position`)",
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `lyrics` (" +
                        "`trackId` TEXT NOT NULL, " +
                        "`source` TEXT NOT NULL, " +
                        "`synced` INTEGER NOT NULL, " +
                        "`lines` TEXT, " +
                        "`fetchedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`trackId`))",
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "DELETE FROM `playlist_tracks` WHERE `rowId` NOT IN (" +
                        "SELECT MIN(`rowId`) FROM `playlist_tracks` " +
                        "GROUP BY `playlistId`, `trackId`)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_playlist_tracks_playlistId_trackId` " +
                        "ON `playlist_tracks` (`playlistId`, `trackId`)",
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `not_interested` (" +
                        "`id` TEXT NOT NULL, " +
                        "`trackId` TEXT NOT NULL, " +
                        "`artist` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`section` TEXT NOT NULL, " +
                        "`syncedAt` INTEGER, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_not_interested_trackId` " +
                        "ON `not_interested` (`trackId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_not_interested_createdAt` " +
                        "ON `not_interested` (`createdAt`)",
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `deletions` (" +
                        "`entityId` TEXT NOT NULL, " +
                        "`entityType` TEXT NOT NULL, " +
                        "`deletedAt` INTEGER NOT NULL, " +
                        "`syncedAt` INTEGER, " +
                        "PRIMARY KEY(`entityId`))",
                )

                db.execSQL("ALTER TABLE `playlists` ADD COLUMN `syncedAt` INTEGER")

                db.execSQL("ALTER TABLE `listening_events` ADD COLUMN `syncedAt` INTEGER")
                db.execSQL(
                    "ALTER TABLE `listening_events` ADD COLUMN `eventId` TEXT NOT NULL DEFAULT ''",
                )
                // hex(randomblob(16)) is SQLite's own source of randomness, so the backfill needs no
                // second pass in Kotlin and cannot collide in practice.
                db.execSQL(
                    "UPDATE `listening_events` SET `eventId` = lower(hex(randomblob(16))) " +
                        "WHERE `eventId` = ''",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_listening_events_eventId` " +
                        "ON `listening_events` (`eventId`)",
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
