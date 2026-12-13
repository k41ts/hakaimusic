package com.hakai.music.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hakai.music.data.local.HakaiDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opens every exported schema version in turn and applies the declared migrations.
 *
 * The helper fails loudly if an entity change ships without a migration, which is exactly the
 * failure a destructive fallback would otherwise hide.
 */
@RunWith(AndroidJUnit4::class)
class HakaiDatabaseMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        HakaiDatabase::class.java,
    )

    @Test
    fun migrateFromV1ToLatest() {
        helper.createDatabase(TEST_DB, 1).close()
        helper.runMigrationsAndValidate(TEST_DB, LATEST_VERSION, true, *MIGRATIONS)
    }

    /** Rows written before the upgrade must survive it, and the new table must be usable after. */
    @Test
    fun migrationOneToTwoKeepsExistingRowsAndAddsSearchHistory() {
        helper.createDatabase(TEST_DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO tracks (id, title, artist, channelId, thumbnailUrl, durationMs, " +
                    "source, addedAt) VALUES ('a', 'Title', 'Artist', NULL, NULL, 1000, " +
                    "'YOUTUBE', NULL)",
            )
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, LATEST_VERSION, true, *MIGRATIONS)

        migrated.query("SELECT id FROM tracks").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("a", cursor.getString(0))
        }
        migrated.execSQL("INSERT INTO search_history (`query`, searchedAt) VALUES ('lofi', 5)")
        migrated.query("SELECT `query` FROM search_history").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("lofi", cursor.getString(0))
        }
    }

    /** The listening log is written by playback and read by the ranking, so it has to survive. */
    @Test
    fun migrationTwoToThreeAddsListeningEvents() {
        helper.createDatabase(TEST_DB, 2).use { db ->
            db.execSQL(
                "INSERT INTO tracks (id, title, artist, channelId, thumbnailUrl, durationMs, " +
                    "source, addedAt) VALUES ('a', 'Title', 'Artist', NULL, NULL, 1000, " +
                    "'YOUTUBE', NULL)",
            )
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, LATEST_VERSION, true, *MIGRATIONS)

        migrated.execSQL(
            "INSERT INTO listening_events (eventId, trackId, startedAt, playDurationMs, completed) " +
                "VALUES ('e1', 'a', 10, 45000, 1)",
        )
        migrated.query("SELECT trackId, playDurationMs FROM listening_events").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("a", cursor.getString(0))
            assertEquals(45_000L, cursor.getLong(1))
        }
    }

    /**
     * The upgrade that made the listening log synchronisable. Existing events must come through it
     * with an id rather than be dropped — the log is the ranking's whole input.
     */
    @Test
    fun migrationThreeToFourBackfillsEventIdsAndKeepsEvents() {
        helper.createDatabase(TEST_DB, 3).use { db ->
            db.execSQL(
                "INSERT INTO tracks (id, title, artist, channelId, thumbnailUrl, durationMs, " +
                    "source, addedAt) VALUES ('a', 'Title', 'Artist', NULL, NULL, 1000, " +
                    "'YOUTUBE', NULL)",
            )
            db.execSQL(
                "INSERT INTO listening_events (trackId, startedAt, playDurationMs, completed) " +
                    "VALUES ('a', 10, 45000, 1)",
            )
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, LATEST_VERSION, true, *MIGRATIONS)

        migrated.query("SELECT eventId, trackId FROM listening_events").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue("backfilled id must not be blank", cursor.getString(0).isNotBlank())
            assertEquals("a", cursor.getString(1))
        }
        migrated.execSQL(
            "INSERT INTO not_interested (id, trackId, artist, createdAt, section, syncedAt) " +
                "VALUES ('f1', 'x', 'Artist', 20, 'TOP_DAILY', NULL)",
        )
        migrated.query("SELECT trackId FROM not_interested").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("x", cursor.getString(0))
        }
    }

    /** Duplicates that predate the unique index must be collapsed, not fail the upgrade. */
    @Test
    fun migrationFourToFiveCollapsesDuplicatePlaylistTracks() {
        helper.createDatabase(TEST_DB, 4).use { db ->
            db.execSQL(
                "INSERT INTO tracks (id, title, artist, channelId, thumbnailUrl, durationMs, " +
                    "source, addedAt) VALUES ('a', 'Title', 'Artist', NULL, NULL, 1000, " +
                    "'YOUTUBE', NULL)",
            )
            db.execSQL(
                "INSERT INTO playlists (id, title, createdAt, updatedAt, syncedAt) " +
                    "VALUES ('p', 'Mix', 1, 2, NULL)",
            )
            repeat(3) { position ->
                db.execSQL(
                    "INSERT INTO playlist_tracks (playlistId, trackId, position) " +
                        "VALUES ('p', 'a', $position)",
                )
            }
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, LATEST_VERSION, true, *MIGRATIONS)

        migrated.query("SELECT COUNT(*) FROM playlist_tracks").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
    }

    /** The lyrics cache is what makes a track heard once show its words with no network at all. */
    @Test
    fun migrationFiveToSixAddsLyricsAndKeepsTheLibrary() {
        helper.createDatabase(TEST_DB, 5).use { db ->
            db.execSQL(
                "INSERT INTO tracks (id, title, artist, channelId, thumbnailUrl, durationMs, " +
                    "source, addedAt) VALUES ('a', 'Title', 'Artist', NULL, NULL, 1000, " +
                    "'YOUTUBE', NULL)",
            )
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, LATEST_VERSION, true, *MIGRATIONS)

        migrated.query("SELECT id FROM tracks").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("a", cursor.getString(0))
        }
        migrated.execSQL(
            "INSERT INTO lyrics (trackId, source, synced, `lines`, fetchedAt) " +
                "VALUES ('a', 'LRCLIB', 1, '[00:01.00]Line', 7)",
        )
        migrated.query("SELECT source FROM lyrics WHERE trackId = 'a'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("LRCLIB", cursor.getString(0))
        }
    }

    /** The stored candidate pool is what a cold start ranks before the catalogue answers. */
    @Test
    fun migrationSixToSevenAddsCandidatePool() {
        helper.createDatabase(TEST_DB, 6).use { db ->
            db.execSQL(
                "INSERT INTO tracks (id, title, artist, channelId, thumbnailUrl, durationMs, " +
                    "source, addedAt) VALUES ('a', 'Title', 'Artist', NULL, NULL, 1000, " +
                    "'YOUTUBE', NULL)",
            )
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, LATEST_VERSION, true, *MIGRATIONS)

        migrated.query("SELECT id FROM tracks").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("a", cursor.getString(0))
        }
        migrated.execSQL(
            "INSERT INTO candidate_pool (trackId, position, title, artist, channelId, " +
                "thumbnailUrl, durationMs, trackSource, sources, seeds) " +
                "VALUES ('b', 0, 'Candidate', NULL, NULL, NULL, NULL, 'YOUTUBE', " +
                "'RELATED_TRACK', 'a')",
        )
        migrated.query("SELECT title FROM candidate_pool WHERE trackId = 'b'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Candidate", cursor.getString(0))
        }
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
        const val LATEST_VERSION = 7
        val MIGRATIONS = arrayOf(
            HakaiDatabase.MIGRATION_1_2,
            HakaiDatabase.MIGRATION_2_3,
            HakaiDatabase.MIGRATION_3_4,
            HakaiDatabase.MIGRATION_4_5,
            HakaiDatabase.MIGRATION_5_6,
            HakaiDatabase.MIGRATION_6_7,
        )
    }
}
