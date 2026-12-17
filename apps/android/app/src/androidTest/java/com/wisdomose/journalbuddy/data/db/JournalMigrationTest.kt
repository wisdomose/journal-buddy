package com.wisdomose.journalbuddy.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Each schema version moves to the next against the exported schemas in app/schemas, keeping the rows. */
@RunWith(AndroidJUnit4::class)
class JournalMigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), JournalDatabase::class.java)

    @Test fun oneToTwoAddsReviewNotesAndKeepsTheOutbox() {
        helper.createDatabase(NAME, 1).use { db ->
            db.execSQL("INSERT INTO outbox (kind, entityId, parentId, payload, baseVersion, state, attempts, lastError, createdAtMillis) VALUES ('ReviewPut', '2026-12-15', NULL, '{}', NULL, 'Failed', 1, 'x', 1)")
        }
        helper.runMigrationsAndValidate(NAME, 2, true).use { db ->
            db.query("SELECT state FROM outbox").use { c ->
                c.moveToFirst()
                assertEquals("Failed", c.getString(0))
            }
            db.execSQL("INSERT INTO review_notes (date, createdAtMillis, local) VALUES ('2026-12-15', 1, '{}')")
            db.query("SELECT COUNT(*) FROM review_notes").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        }
    }

    private companion object {
        const val NAME = "migration-test"
    }
}
