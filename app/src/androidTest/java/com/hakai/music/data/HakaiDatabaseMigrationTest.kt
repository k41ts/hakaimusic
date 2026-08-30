package com.hakai.music.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hakai.music.data.local.HakaiDatabase
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opens every exported schema version in turn and applies the declared migrations.
 *
 * At version 1 this proves the exported schema matches the entities. Its real value arrives with
 * version 2: the helper fails loudly if a future entity change ships without a migration, which is
 * exactly the failure a destructive fallback would otherwise hide.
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
        helper.runMigrationsAndValidate(TEST_DB, LATEST_VERSION, true)
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
        const val LATEST_VERSION = 1
    }
}
