package com.wisdomose.journalbuddy.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The outbox's bookkeeping in Room (issue #3): an attempt is counted once, and only the state changes. */
@RunWith(AndroidJUnit4::class)
class RoomStoreOutboxTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), JournalDatabase::class.java).build()
    private val dao = db.dao()
    private val store = RoomStore(db)

    @After fun tearDown() = db.close()

    private suspend fun write(payload: String = "v1"): OutboxEntity {
        val seq = dao.upsertWrite(OutboxEntity(kind = WriteKind.ReviewPut, entityId = "2026-12-15", payload = payload, baseVersion = null, createdAtMillis = 1))
        return dao.outboxNow().single { it.seq == seq }
    }

    @Test fun sentThenPutBackCountsOneAttempt() = runBlocking {
        val w = write()
        store.markSent(w)
        store.backToPending(w, "http 502")
        val row = dao.outboxNow().single()
        assertEquals(1, row.attempts)
        assertEquals(WriteState.Pending, row.state)
        assertEquals("http 502", row.lastError)

        store.markSent(row)
        store.markFailed(row, "validation_failed")
        val failed = dao.writesFor("2026-12-15").single()
        assertEquals(2, failed.attempts)
        assertEquals(WriteState.Failed, failed.state)
    }

    @Test fun aStaleCopyDoesNotOverwriteTheRow() = runBlocking {
        val stale = write("v1")
        dao.upsertWrite(stale.copy(payload = "v2")) // a newer change merged into the same row
        store.markSent(stale)
        store.backToPending(stale, "http 502")
        assertEquals("v2", dao.outboxNow().single().payload)
    }

    @Test fun aRemovedWriteStaysRemoved() = runBlocking {
        val w = write()
        store.markSent(w)
        store.remove(w)
        store.backToPending(w, "http 502")
        store.markFailed(w, "x")
        assertTrue(dao.writesFor("2026-12-15").isEmpty())
    }
}
