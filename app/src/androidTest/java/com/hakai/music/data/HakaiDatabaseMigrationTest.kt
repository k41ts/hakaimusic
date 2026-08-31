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
            "INSERT INTO listening_events (trackId, startedAt, playDurationMs, completed) " +
                "VALUES ('a', 10, 45000, 1)",
        )
        migrated.query("SELECT trackId, playDurationMs FROM listening_events").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("a", cursor.getString(0))
            assertEquals(45_000L, cursor.getLong(1))
        }
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
        const val LATEST_VERSION = 3
        val MIGRATIONS = arrayOf(HakaiDatabase.MIGRATION_1_2, HakaiDatabase.MIGRATION_2_3)
    }
}
