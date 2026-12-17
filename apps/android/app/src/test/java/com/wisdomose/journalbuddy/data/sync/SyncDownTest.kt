package com.wisdomose.journalbuddy.data.sync

import com.wisdomose.journalbuddy.api.models.SyncDeletedDto
import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.db.toEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** GET /sync paging and how a page lands on the phone (PLAN.md §9). */
class SyncDownTest {
    private val store = FakeStore()
    private val gateway = FakeGateway()
    private val sync = SyncDown(gateway, store, today = { LocalDate.parse("2026-12-15") })

    @Test
    fun `a first sync pages until hasMore is false, storing each page's cursor, and reports progress`() = runTest {
        gateway.pages += Outcome.Ok(page("c1", hasMore = true, trades = listOf(trade("t1"), trade("t2")), accounts = listOf(account("a1"))))
        gateway.pages += Outcome.Ok(page("c2", hasMore = false, trades = listOf(trade("t3"))))
        val progress = mutableListOf<Pair<Int, Boolean>>()

        val result = sync.run { received, first -> progress += received to first }

        assertEquals(SyncResult.Done(4), result)
        assertEquals(listOf("GET /sync since=null", "GET /sync since=c1", "GET /fx-rates 2026-12-09 2026-12-15"), gateway.calls)
        assertEquals(listOf(3 to true, 4 to true), progress)
        assertEquals("c2", store.storedCursor)
        assertEquals(setOf("t1", "t2", "t3"), store.trades.keys)
    }

    @Test
    fun `a later sync starts from the stored cursor`() = runTest {
        store.storedCursor = "c9"
        gateway.pages += Outcome.Ok(page("c10"))
        sync.run { _, first -> assertFalse(first) }
        assertEquals("GET /sync since=c9", gateway.calls.first())
    }

    @Test
    fun `tombstones and soft-deleted trades remove the phone's rows and their writes`() = runTest {
        store.trades["t1"] = trade("t1").toEntity(SyncState.Synced, false)
        store.trades["t2"] = trade("t2").toEntity(SyncState.Synced, false)
        store.trades["t3"] = trade("t3").toEntity(SyncState.Pending, false)
        store.outbox += putWrite(1, "t3", 1)
        store.accounts["a1"] = account("a1")
        gateway.pages += Outcome.Ok(
            page(
                "c1",
                trades = listOf(trade("t2", deletedAt = "2026-12-15T10:00:00Z")),
                deleted = listOf(SyncDeletedDto(SyncDeletedDto.Type.trade, "t1"), SyncDeletedDto(SyncDeletedDto.Type.trade, "t3"), SyncDeletedDto(SyncDeletedDto.Type.account, "a1")),
            ),
        )

        sync.run()

        assertTrue(store.trades.isEmpty())
        assertTrue("a change to a trade deleted on the server has nothing left to apply to", store.outbox.isEmpty())
        assertTrue(store.accounts.isEmpty())
    }

    @Test
    fun `a trade with a change waiting in the outbox keeps the phone's copy until the server answers it`() = runTest {
        store.trades["t1"] = trade("t1", version = 1, notes = "mine").toEntity(SyncState.Pending, false)
        store.outbox += putWrite(1, "t1", 1)
        gateway.pages += Outcome.Ok(page("c1", trades = listOf(trade("t1", version = 2, notes = "server"), trade("t2"))))

        sync.run()

        assertEquals("mine", store.trades.getValue("t1").body.notes)
        assertEquals(SyncState.Pending, store.trades.getValue("t1").sync)
        assertTrue(store.trades.containsKey("t2"))
    }

    @Test
    fun `a review waiting in the outbox is not overwritten either`() {
        val plan = SyncPage.plan(page("c", reviews = listOf(review("2026-12-14"), review("2026-12-15"))), emptySet(), setOf("2026-12-15"))
        assertEquals(listOf("2026-12-14"), plan.reviews.map { it.date })
    }

    @Test
    fun `a cursor the server doesn't know starts a first sync again`() = runTest {
        store.storedCursor = "stale"
        gateway.pages += Outcome.Refused(400, "bad_cursor")
        gateway.pages += Outcome.Ok(page("fresh"))

        assertEquals(SyncResult.Done(0), sync.run())
        assertEquals(listOf("GET /sync since=stale", "GET /sync since=null"), gateway.calls.take(2))
        assertEquals("fresh", store.storedCursor)
    }

    @Test
    fun `offline, nothing changes and the cursor stays`() = runTest {
        store.storedCursor = "c1"
        gateway.pages += Outcome.Retry("unreachable", connection = true)
        val result = sync.run()
        assertEquals(SyncResult.Failed("unreachable", offline = true), result)
        assertEquals("c1", store.storedCursor)
    }

    @Test
    fun `a page cut off halfway leaves the last whole page's cursor`() = runTest {
        gateway.pages += Outcome.Ok(page("c1", hasMore = true, trades = listOf(trade("t1"))))
        gateway.pages += Outcome.Retry("reset", connection = true)
        sync.run()
        assertEquals("c1", store.storedCursor)
        assertNull(store.trades["t2"])
    }

    private fun backdated(id: String, openedAt: String) = trade(id).copy(openedAt = openedAt, tradingDay = openedAt.take(10))

    @Test
    fun `FX rates go back to the earliest open or unsynced trade, in calls of 31 days at most`() = runTest {
        store.trades["old"] = backdated("old", "2026-10-01T08:00:00.000Z").toEntity(SyncState.Pending, localOnly = true)
        gateway.pages += Outcome.Ok(page("c1"))
        sync.run()
        assertEquals(
            listOf("GET /fx-rates 2026-11-15 2026-12-15", "GET /fx-rates 2026-10-15 2026-11-14", "GET /fx-rates 2026-09-25 2026-10-14"),
            gateway.calls.filter { it.startsWith("GET /fx-rates") },
        )
    }

    @Test
    fun `a closed synced trade doesn't widen the FX window`() = runTest {
        store.trades["old"] = backdated("old", "2026-10-01T08:00:00.000Z").copy(status = com.wisdomose.journalbuddy.api.models.TradeDto.Status.closed)
            .toEntity(SyncState.Synced, localOnly = false)
        gateway.pages += Outcome.Ok(page("c1"))
        sync.run()
        assertEquals(listOf("GET /fx-rates 2026-12-09 2026-12-15"), gateway.calls.filter { it.startsWith("GET /fx-rates") })
    }

    @Test
    fun `an open synced trade widens the FX window, and a failed call stops the paging`() = runTest {
        store.trades["old"] = backdated("old", "2026-11-01T08:00:00.000Z").toEntity(SyncState.Synced, localOnly = false)
        gateway.pages += Outcome.Ok(page("c1"))
        gateway.rates = { _, _ -> Outcome.Retry("unreachable", connection = true) }
        assertEquals(SyncResult.Done(0), sync.run())
        assertEquals(listOf("GET /fx-rates 2026-11-15 2026-12-15"), gateway.calls.filter { it.startsWith("GET /fx-rates") })
    }

    @Test
    fun `the FX window goes back a year at most`() = runTest {
        store.trades["old"] = backdated("old", "2024-01-01T08:00:00.000Z").toEntity(SyncState.Pending, localOnly = true)
        gateway.pages += Outcome.Ok(page("c1"))
        sync.run()
        val calls = gateway.calls.filter { it.startsWith("GET /fx-rates") }
        assertEquals("GET /fx-rates 2025-12-14 2026-01-08", calls.last())
        assertEquals(12, calls.size)
    }
}
