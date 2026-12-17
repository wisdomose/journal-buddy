package com.wisdomose.journalbuddy.data.journal

import androidx.room.InvalidationTracker
import com.wisdomose.journalbuddy.data.db.JournalDao
import com.wisdomose.journalbuddy.data.db.JournalDatabase
import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.db.UploadState
import com.wisdomose.journalbuddy.data.db.toEntity
import com.wisdomose.journalbuddy.data.sync.FakeGateway
import com.wisdomose.journalbuddy.data.sync.FakeStore
import com.wisdomose.journalbuddy.data.sync.localShot
import com.wisdomose.journalbuddy.data.sync.trade
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** PLAN.md §9 in [Journal]: offline, a synced screenshot can't be relabelled, moved or removed. */
class JournalScreenshotsTest {
    private val synced = trade("t1").toEntity(SyncState.Synced, localOnly = false)
    private val madeOffline = trade("t2", version = 0).toEntity(SyncState.Pending, localOnly = true)
    private val uploaded = localShot("s1", "t1", "/x").copy(upload = UploadState.Ready, remoteUrl = "https://r2/s1", localPath = null, version = 1)

    /** A DAO that knows [trades] and records every call; nothing else in it is used by the paths tested. */
    private class Fake(trades: List<TradeEntity>) {
        val calls = mutableListOf<String>()
        var kicks = 0
        private val byId = trades.associateBy { it.id }
        val dao = Proxy.newProxyInstance(JournalDao::class.java.classLoader, arrayOf(JournalDao::class.java)) { _, method, args ->
            calls += method.name
            when (method.name) {
                "tradeNow" -> byId[args[0] as String]
                else -> Unit
            }
        } as JournalDao
        val db = object : JournalDatabase() {
            override fun dao() = this@Fake.dao
            override fun createInvalidationTracker(): InvalidationTracker = error("not used")
            override fun clearAllTables() = Unit
        }
        val journal = Journal(db, kick = { kicks++ }, edits = TradeEdits(FakeGateway(), FakeStore()) {})
        val writes get() = calls.filter { it != "tradeNow" }
    }

    private suspend fun refused(block: suspend () -> Unit): SaveRefused.Reason? =
        try { block(); null } catch (e: SaveRefused) { e.reason }

    @Test
    fun `offline, a synced screenshot can't be relabelled`() = runTest {
        val f = Fake(listOf(synced))
        assertEquals(SaveRefused.Reason.ReadOnlyOffline, refused { f.journal.labelScreenshot(uploaded, "M15 · Entry", online = false) })
        assertEquals(emptyList<String>(), f.writes)
        assertEquals(0, f.kicks)
    }

    @Test
    fun `offline, a synced screenshot can't be moved`() = runTest {
        val f = Fake(listOf(synced))
        assertEquals(SaveRefused.Reason.ReadOnlyOffline, refused { f.journal.moveScreenshot(uploaded, 1, online = false) })
        assertEquals(emptyList<String>(), f.writes)
        assertEquals(0, f.kicks)
    }

    @Test
    fun `offline, a synced screenshot can't be removed`() = runTest {
        val f = Fake(listOf(synced))
        assertEquals(SaveRefused.Reason.ReadOnlyOffline, refused { f.journal.removeScreenshot(uploaded, online = false) })
        assertEquals(emptyList<String>(), f.writes)
        assertEquals(0, f.kicks)
    }

    @Test
    fun `offline, a screenshot added offline can be relabelled, even on a synced trade`() = runTest {
        val f = Fake(listOf(synced))
        f.journal.labelScreenshot(localShot("s2", "t1", "/x"), "H1", online = false)
        assertEquals(listOf("upsertScreenshots"), f.writes)
        assertEquals(1, f.kicks)
    }

    @Test
    fun `offline, any screenshot of a trade made offline can be relabelled`() = runTest {
        val f = Fake(listOf(madeOffline))
        f.journal.labelScreenshot(uploaded.copy(tradeId = "t2"), "H1", online = false)
        assertEquals(listOf("upsertScreenshots"), f.writes)
    }

    @Test
    fun `online, a synced screenshot can be relabelled`() = runTest {
        val f = Fake(listOf(synced))
        f.journal.labelScreenshot(uploaded, "H1", online = true)
        assertTrue("upsertScreenshots" in f.writes)
        assertEquals(1, f.kicks)
    }
}
