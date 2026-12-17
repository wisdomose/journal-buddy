package com.wisdomose.journalbuddy.data.journal

import androidx.room.InvalidationTracker
import com.wisdomose.journalbuddy.data.db.JournalDao
import com.wisdomose.journalbuddy.data.db.JournalDatabase
import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.db.WriteState
import com.wisdomose.journalbuddy.data.db.toEntity
import com.wisdomose.journalbuddy.data.sync.FakeGateway
import com.wisdomose.journalbuddy.data.sync.FakeStore
import com.wisdomose.journalbuddy.data.sync.Outcome
import com.wisdomose.journalbuddy.data.sync.put
import com.wisdomose.journalbuddy.data.sync.putWrite
import com.wisdomose.journalbuddy.data.sync.trade
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** PLAN.md §9 "Online only": a synced trade is edited and deleted through the API, never the outbox (issue #5). */
class TradeEditsTest {
    private val store = FakeStore()
    private val gateway = FakeGateway()
    private var syncs = 0
    private val edits = TradeEdits(gateway, store) { syncs++ }

    private val synced = trade("t1", version = 4).toEntity(SyncState.Synced, localOnly = false)
    private val madeOffline = trade("t2", version = 0).toEntity(SyncState.Pending, localOnly = true)

    init {
        store.trades["t1"] = synced
    }

    // ---- TradeEdits ----

    @Test
    fun `an edit is a PUT with If-Match, the server's answer replaces the phone's, then a sync`() = runTest {
        // A close made offline, not yet sent: the edit carries it, so it is dropped.
        store.outbox += putWrite(1, "t1", 4, notes = "closed offline")
        gateway.putTrade = { id, body, _ -> Outcome.Ok(trade(id, version = 5, notes = body.notes)) }

        val r = edits.put(synced, put(notes = "edited"))

        assertEquals(listOf("PUT /trades/t1 If-Match=4 clientUpdatedAt=2026-12-15T09:00:00.000Z"), gateway.calls)
        assertEquals(TradeEdit.Ok(trade("t1", version = 5, notes = "edited")), r)
        val row = store.trades.getValue("t1")
        assertEquals(5, row.version)
        assertEquals(SyncState.Synced, row.sync)
        assertTrue(store.outbox.isEmpty())
        assertEquals(1, syncs)
    }

    @Test
    fun `an edit leaves a write already on its way alone`() = runTest {
        store.outbox += putWrite(1, "t1", 4).copy(state = WriteState.Sent)
        edits.put(synced, put(notes = "edited"))
        assertEquals(WriteState.Sent, store.outbox.single().state)
    }

    @Test
    fun `a 409 keeps the server's copy and the phone's change as a conflict note`() = runTest {
        gateway.putTrade = { id, _, _ -> Outcome.Conflict(trade(id, version = 7, notes = "changed elsewhere")) }

        assertEquals(TradeEdit.ChangedElsewhere, edits.put(synced, put(notes = "mine")))

        assertEquals("changed elsewhere", store.trades.getValue("t1").body.notes)
        val (id, local) = store.notes.single()
        assertEquals("t1", id)
        assertTrue(local.contains("mine"))
        assertTrue(store.outbox.isEmpty())
    }

    @Test
    fun `no connection is an error, and nothing is changed or queued`() = runTest {
        gateway.putTrade = { _, _, _ -> Outcome.Retry("timeout", connection = true) }

        assertEquals(TradeEdit.Offline, edits.put(synced, put(notes = "edited")))

        assertEquals(synced, store.trades.getValue("t1"))
        assertTrue(store.outbox.isEmpty())
        assertEquals(0, syncs)
    }

    @Test
    fun `a refusal or a server error is an error, and nothing is changed or queued`() = runTest {
        gateway.putTrade = { _, _, _ -> Outcome.Refused(422, "validation_failed") }
        assertEquals(TradeEdit.Failed("validation_failed"), edits.put(synced, put()))
        gateway.putTrade = { _, _, _ -> Outcome.Retry("http 502") }
        assertEquals(TradeEdit.Failed("http 502"), edits.put(synced, put()))
        assertEquals(synced, store.trades.getValue("t1"))
        assertTrue(store.outbox.isEmpty())
    }

    @Test
    fun `an edit of a trade deleted elsewhere drops it`() = runTest {
        gateway.putTrade = { _, _, _ -> Outcome.Refused(404, "not_found") }
        assertEquals(TradeEdit.ChangedElsewhere, edits.put(synced, put()))
        assertFalse(store.trades.containsKey("t1"))
    }

    @Test
    fun `a delete is a DELETE with If-Match, then the trade is gone and a sync runs`() = runTest {
        store.outbox += putWrite(1, "t1", 4)
        assertEquals(TradeEdit.Ok(null), edits.delete(synced))
        assertEquals(listOf("DELETE /trades/t1 If-Match=4"), gateway.calls)
        assertFalse(store.trades.containsKey("t1"))
        assertTrue(store.outbox.isEmpty())
        assertEquals(1, syncs)
    }

    @Test
    fun `deleting what is already gone is done`() = runTest {
        gateway.deleteTrade = { _, _ -> Outcome.Refused(404, "not_found") }
        assertEquals(TradeEdit.Ok(null), edits.delete(synced))
        assertFalse(store.trades.containsKey("t1"))
    }

    @Test
    fun `a delete answered 409 keeps the server's copy`() = runTest {
        gateway.deleteTrade = { id, _ -> Outcome.Conflict(trade(id, version = 9)) }
        assertEquals(TradeEdit.ChangedElsewhere, edits.delete(synced))
        assertEquals(9, store.trades.getValue("t1").version)
    }

    @Test
    fun `a delete without a connection is an error, and the trade stays`() = runTest {
        gateway.deleteTrade = { _, _ -> Outcome.Retry("timeout", connection = true) }
        assertEquals(TradeEdit.Offline, edits.delete(synced))
        assertEquals(synced, store.trades.getValue("t1"))
        assertTrue(store.outbox.isEmpty())
    }

    // ---- Where Journal sends each change ----

    @Test
    fun `a new trade, one made offline and not synced, and a close all go through the outbox`() {
        assertEquals(TradeRoute.Way.Outbox, TradeRoute.save(null, online = true, closingOnly = false))
        assertEquals(TradeRoute.Way.Outbox, TradeRoute.save(madeOffline, online = true, closingOnly = false))
        assertEquals(TradeRoute.Way.Outbox, TradeRoute.save(madeOffline, online = false, closingOnly = false))
        assertEquals(TradeRoute.Way.Outbox, TradeRoute.save(synced, online = false, closingOnly = true))
        assertEquals(TradeRoute.Way.Outbox, TradeRoute.delete(madeOffline, online = false))
    }

    @Test
    fun `editing or deleting a synced trade goes to the API, and offline is refused`() {
        assertEquals(TradeRoute.Way.Api, TradeRoute.save(synced, online = true, closingOnly = false))
        assertEquals(TradeRoute.Way.ReadOnlyOffline, TradeRoute.save(synced, online = false, closingOnly = false))
        assertEquals(TradeRoute.Way.Api, TradeRoute.delete(synced, online = true))
        assertEquals(TradeRoute.Way.ReadOnlyOffline, TradeRoute.delete(synced, online = false))
    }

    /** A Journal over a DAO that knows [trades] and records every call; the outbox is never touched on these paths. */
    private inner class Wired(vararg trades: TradeEntity) {
        val calls = mutableListOf<String>()
        var kicks = 0
        private val byId = trades.associateBy { it.id }
        private val dao = Proxy.newProxyInstance(JournalDao::class.java.classLoader, arrayOf(JournalDao::class.java)) { _, method, args ->
            calls += method.name
            if (method.name == "tradeNow") byId[args[0] as String] else error("not expected: ${method.name}")
        } as JournalDao
        private val db = object : JournalDatabase() {
            override fun dao() = this@Wired.dao
            override fun createInvalidationTracker(): InvalidationTracker = error("not used")
            override fun clearAllTables() = Unit
        }
        val journal = Journal(db, kick = { kicks++ }, edits = edits)
    }

    private suspend fun refused(block: suspend () -> Unit): SaveRefused.Reason? =
        try { block(); null } catch (e: SaveRefused) { e.reason }

    @Test
    fun `Journal saves a synced trade through the API and queues nothing`() = runTest {
        val w = Wired(synced)
        gateway.putTrade = { id, _, _ -> Outcome.Ok(trade(id, version = 5, notes = "edited")) }

        val saved = w.journal.saveTrade("t1", put(notes = "edited"), online = true)

        assertEquals(5, saved.version)
        assertEquals("only read", listOf("tradeNow"), w.calls)
        assertEquals(0, w.kicks)
        assertEquals(1, gateway.calls.size)
    }

    @Test
    fun `Journal sends the version the edit was made against, not a newer synced one`() = runTest {
        val w = Wired(synced)
        val opened = synced.version - 1
        gateway.putTrade = { id, _, _ -> Outcome.Conflict(trade(id, version = synced.version)) }

        assertEquals(SaveRefused.Reason.ChangedElsewhere, refused { w.journal.saveTrade("t1", put(notes = "edited"), online = true, baseVersion = opened) })
        assertEquals(true, gateway.calls.single().contains("If-Match=$opened"))
    }

    @Test
    fun `Journal shows a lost connection as an error and queues nothing`() = runTest {
        val w = Wired(synced)
        gateway.putTrade = { _, _, _ -> Outcome.Retry("timeout", connection = true) }
        assertEquals(SaveRefused.Reason.Offline, refused { w.journal.saveTrade("t1", put(notes = "edited"), online = true) })
        assertEquals(listOf("tradeNow"), w.calls)
        assertEquals(0, w.kicks)
    }

    @Test
    fun `Journal shows a 409 as changed elsewhere`() = runTest {
        val w = Wired(synced)
        gateway.putTrade = { id, _, _ -> Outcome.Conflict(trade(id, version = 7)) }
        assertEquals(SaveRefused.Reason.ChangedElsewhere, refused { w.journal.saveTrade("t1", put(), online = true) })
    }

    @Test
    fun `Journal refuses an edit of a synced trade offline without calling the server`() = runTest {
        val w = Wired(synced)
        assertEquals(SaveRefused.Reason.ReadOnlyOffline, refused { w.journal.saveTrade("t1", put(), online = false) })
        assertTrue(gateway.calls.isEmpty())
    }

    @Test
    fun `Journal deletes a synced trade through the API and queues nothing`() = runTest {
        val w = Wired(synced)
        w.journal.deleteTrade(synced, online = true)
        assertEquals(listOf("DELETE /trades/t1 If-Match=4"), gateway.calls)
        assertEquals(listOf("tradeNow"), w.calls)
        assertEquals(0, w.kicks)
    }

    @Test
    fun `Journal shows a failed delete as an error`() = runTest {
        val w = Wired(synced)
        gateway.deleteTrade = { _, _ -> Outcome.Retry("http 503") }
        assertEquals(SaveRefused.Reason.Failed, refused { w.journal.deleteTrade(synced, online = true) })
        assertTrue(store.trades.containsKey("t1"))
    }
}
