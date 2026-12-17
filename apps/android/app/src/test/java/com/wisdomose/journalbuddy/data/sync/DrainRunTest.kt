package com.wisdomose.journalbuddy.data.sync

import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.db.toEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The outbox worker's run and the gate that decides when a write needs a new one (issue #3). */
class DrainRunTest {
    private var clock = 1_000_000L
    private val enqueued = mutableListOf<Long>()
    private val gate = DrainGate(now = { clock }, enqueue = { enqueued += it })
    private val store = FakeStore()
    private val gateway = FakeGateway()
    private var owner = true

    private fun drain() = DrainRun(gate, Outbox(gateway, store), checkOwner = { owner }, syncDown = { SyncDown(gateway, store).run() })

    private fun localTrade(id: String) {
        store.trades[id] = trade(id, 0).toEntity(SyncState.Pending, localOnly = true)
    }

    @Test
    fun `everything is sent, then the sync down is the last step`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)

        assertEquals(DrainEnd.Done, drain().run())

        assertTrue(gateway.calls.first().startsWith("PUT /trades/t1"))
        assertTrue(gateway.calls.indexOfFirst { it.startsWith("GET /sync") } > 0)
        assertTrue(store.outbox.isEmpty())
        assertTrue("nothing new to enqueue", enqueued.isEmpty())
    }

    @Test
    fun `a write made while the run is sending is sent in the same run, before the sync down`() = runTest {
        localTrade("t1"); localTrade("t2")
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { id, _, _ ->
            if (id == "t1") {
                store.outbox += putWrite(2, "t2", null)
                gate.kick()
            }
            Outcome.Ok(trade(id))
        }

        assertEquals(DrainEnd.Done, drain().run())

        val puts = gateway.calls.filter { it.startsWith("PUT /trades") }
        assertEquals(2, puts.size)
        assertEquals("the sync down comes after both", 1, gateway.calls.count { it.startsWith("GET /sync") })
        assertTrue(gateway.calls.last().startsWith("GET /sync") || gateway.calls.last().startsWith("GET /fx-rates"))
        assertTrue("the running drain took the kick, no second worker", enqueued.isEmpty())
    }

    @Test
    fun `a write made during the sync down goes round once more`() = runTest {
        localTrade("t2")
        var syncs = 0
        val run = DrainRun(gate, Outbox(gateway, store), { true }) {
            if (syncs++ == 0) {
                store.outbox += putWrite(1, "t2", null)
                gate.kick()
            }
            SyncResult.Done(0)
        }

        assertEquals(DrainEnd.Done, run.run())

        assertEquals(2, syncs)
        assertTrue(store.outbox.isEmpty())
        assertTrue(enqueued.isEmpty())
    }

    @Test
    fun `a write that has to wait doesn't stop the sync down, and the run asks for a retry`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { _, _, _ -> Outcome.Retry("fx_rate_unavailable") }

        assertEquals(DrainEnd.Retry, drain().run())
        assertTrue(gateway.calls.any { it.startsWith("GET /sync") })
    }

    @Test
    fun `a refused write doesn't make the run retry`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        store.shots["s1"] = localShot("s1", "t1", "/nowhere")
        gateway.putTrade = { _, _, _ -> Outcome.Refused(400, "size_off_step") }

        assertEquals(DrainEnd.Done, drain().run())
        assertTrue(gateway.calls.any { it.startsWith("GET /sync") })
    }

    @Test
    fun `offline, the sync down isn't tried`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { _, _, _ -> Outcome.Retry("timeout", connection = true) }

        assertEquals(DrainEnd.Retry, drain().run())
        assertTrue(gateway.calls.none { it.startsWith("GET /sync") })
    }

    @Test
    fun `a 429 ends the run with the server's wait, and nothing calls the server before it is over`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { _, _, _ -> Outcome.Retry("too_many_requests", retryAfterMillis = 30_000) }

        assertEquals(DrainEnd.Later(30_000), drain().run())
        assertTrue(gateway.calls.none { it.startsWith("GET /sync") })

        // A write made meanwhile is queued for when the wait is over, not at once.
        clock += 10_000
        gate.kick()
        assertEquals(listOf(20_000L), enqueued)

        // A drain started early (another kick, the app opening) waits too.
        gateway.calls.clear()
        assertEquals(DrainEnd.Later(20_000), drain().run())
        assertTrue(gateway.calls.isEmpty())

        clock += 20_000
        gateway.putTrade = { id, _, _ -> Outcome.Ok(trade(id)) }
        assertEquals(DrainEnd.Done, drain().run())
    }

    @Test
    fun `a 429 on the sync down is honoured too`() = runTest {
        gateway.pages += Outcome.Retry("too_many_requests", retryAfterMillis = 5_000)
        assertEquals(DrainEnd.Later(5_000), drain().run())
    }

    @Test
    fun `a 401 ends the run signed out`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { _, _, _ -> Outcome.SignedOut }
        assertEquals(DrainEnd.SignedOut, drain().run())
    }

    @Test
    fun `an owner that can't be checked yet is a retry, with nothing sent`() = runTest {
        owner = false
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        assertEquals(DrainEnd.Retry, drain().run())
        assertTrue(gateway.calls.isEmpty())
    }

    // ---- The gate ----

    @Test
    fun `with no drain running, every kick enqueues one that replaces the last`() {
        repeat(30) { gate.kick() }
        assertEquals("thirty writes, one unique work replaced each time", List(30) { 0L }, enqueued)
    }

    @Test
    fun `a kick while a drain runs only marks it dirty`() {
        gate.start()
        gate.kick()
        assertTrue(enqueued.isEmpty())
        assertTrue(gate.takeDirty())
    }

    @Test
    fun `a kick after the drain's last look enqueues a new one`() {
        val id = gate.start()
        assertEquals(false, gate.again())
        gate.kick()
        assertEquals(listOf(0L), enqueued)
        gate.end(id)
        assertEquals("not twice", listOf(0L), enqueued)
    }

    @Test
    fun `a drain that stops early enqueues a new one for a kick it didn't look at`() {
        val id = gate.start()
        gate.kick()
        gate.end(id)
        assertEquals(listOf(0L), enqueued)
    }

    @Test
    fun `a cancelled drain ending late leaves the one that replaced it alone`() {
        val old = gate.start()
        gate.start()
        gate.end(old)
        gate.kick()
        assertTrue("the new drain is still running and takes the kick", enqueued.isEmpty())
    }
}
