package com.wisdomose.journalbuddy.data.sync

import com.wisdomose.journalbuddy.api.models.PutDailyReviewDto
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.db.OutboxEntity
import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.db.UploadState
import com.wisdomose.journalbuddy.data.db.WriteKind
import com.wisdomose.journalbuddy.data.db.WriteState
import com.wisdomose.journalbuddy.data.db.toEntity
import com.wisdomose.journalbuddy.data.journal.Coalesce
import com.wisdomose.journalbuddy.data.journal.TradeDeletion
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The outbox's state machine (PLAN.md §9): pending → sent → confirmed; 409; 503; refusals. */
class OutboxTest {
    private val store = FakeStore()
    private val gateway = FakeGateway()
    private val logs = mutableListOf<String>()
    private val outbox = Outbox(gateway, store) { logs += it }

    private fun localTrade(id: String, version: Long = 0, localOnly: Boolean = true) {
        store.trades[id] = trade(id, version).toEntity(SyncState.Pending, localOnly)
    }

    @Test
    fun `a new trade is sent without If-Match, then the server's copy replaces the phone's`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", baseVersion = null)
        var seenState: WriteState? = null
        gateway.putTrade = { id, _, _ ->
            seenState = store.outbox.single().state
            Outcome.Ok(trade(id, version = 1, notes = "server"))
        }

        assertEquals(Drain.Done, outbox.sendTrades())

        assertEquals("the write is marked sent while it is on its way", WriteState.Sent, seenState)
        assertEquals(listOf("PUT /trades/t1 If-Match=null clientUpdatedAt=2026-12-15T09:00:00.000Z"), gateway.calls)
        assertTrue("confirmed writes leave the outbox", store.outbox.isEmpty())
        val row = store.trades.getValue("t1")
        assertEquals(SyncState.Synced, row.sync)
        assertFalse(row.localOnly)
        assertEquals("server", row.body.notes)
    }

    @Test
    fun `a change to a synced trade is sent with its version as If-Match`() = runTest {
        localTrade("t1", version = 4, localOnly = false)
        store.outbox += putWrite(1, "t1", baseVersion = 4)
        outbox.sendTrades()
        assertTrue(gateway.calls.single().contains("If-Match=4"))
    }

    @Test
    fun `a 409 keeps the server's copy and the phone's version as a conflict note`() = runTest {
        localTrade("t1", version = 4, localOnly = false)
        store.outbox += putWrite(1, "t1", baseVersion = 4, notes = "closed offline")
        gateway.putTrade = { id, _, _ -> Outcome.Conflict(trade(id, version = 6, notes = "changed elsewhere")) }

        assertEquals(Drain.Done, outbox.sendTrades())

        val row = store.trades.getValue("t1")
        assertEquals(6, row.version)
        assertEquals("changed elsewhere", row.body.notes)
        assertEquals(SyncState.Synced, row.sync)
        assertTrue(store.outbox.isEmpty())
        val (tradeId, local) = store.notes.single()
        assertEquals("t1", tradeId)
        assertTrue(local.contains("closed offline"))
    }

    @Test
    fun `503 fx_rate_unavailable puts the write back to pending and asks for a retry, without stopping the others`() = runTest {
        localTrade("t1"); localTrade("t2")
        store.outbox += putWrite(1, "t1", null)
        store.outbox += putWrite(2, "t2", null)
        gateway.putTrade = { id, _, _ -> if (id == "t1") Outcome.Retry("fx_rate_unavailable") else Outcome.Ok(trade(id)) }

        assertEquals(Drain.Retry, outbox.sendTrades())

        val left = store.outbox.single()
        assertEquals("t1", left.entityId)
        assertEquals(WriteState.Pending, left.state)
        assertEquals("fx_rate_unavailable", left.lastError)
        assertEquals(SyncState.Synced, store.trades.getValue("t2").sync)
        assertEquals(SyncState.Pending, store.trades.getValue("t1").sync)
    }

    @Test
    fun `no connection stops the run at once`() = runTest {
        localTrade("t1"); localTrade("t2")
        store.outbox += putWrite(1, "t1", null)
        store.outbox += putWrite(2, "t2", null)
        gateway.putTrade = { _, _, _ -> Outcome.Retry("timeout", connection = true) }

        assertEquals(Drain.Retry, outbox.sendTrades())
        assertEquals(1, gateway.calls.size)
        assertTrue(store.outbox.all { it.state == WriteState.Pending })
    }

    @Test
    fun `a write left sent by a killed run is sent again with the same replay key`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null).copy(state = WriteState.Sent)
        outbox.sendTrades()
        assertTrue(gateway.calls.single().endsWith("clientUpdatedAt=2026-12-15T09:00:00.000Z"))
        assertTrue(store.outbox.isEmpty())
    }

    @Test
    fun `a refusal marks the write failed and the trade not synced, and it is not sent again`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { _, _, _ -> Outcome.Refused(400, "size_off_step") }

        assertEquals(Drain.Done, outbox.sendTrades())
        assertEquals(WriteState.Failed, store.outbox.single().state)
        assertEquals(SyncState.Failed, store.trades.getValue("t1").sync)

        gateway.calls.clear()
        outbox.sendTrades()
        assertTrue(gateway.calls.isEmpty())
    }

    @Test
    fun `a 401 stops the run and keeps the write for the next sign-in`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { _, _, _ -> Outcome.SignedOut }
        assertEquals(Drain.SignedOut, outbox.sendTrades())
        assertEquals(WriteState.Pending, store.outbox.single().state)
    }

    @Test
    fun `a change made while the first was on its way goes up against the server's new version`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { id, _, ifMatch ->
            if (ifMatch == null) store.outbox += putWrite(2, "t1", null, notes = "second") // made meanwhile
            Outcome.Ok(trade(id, version = (ifMatch ?: 0) + 1))
        }

        outbox.sendTrades()

        assertEquals(
            listOf(
                "PUT /trades/t1 If-Match=null clientUpdatedAt=2026-12-15T09:00:00.000Z",
                "PUT /trades/t1 If-Match=1 clientUpdatedAt=2026-12-15T09:00:00.000Z",
            ),
            gateway.calls,
        )
        assertEquals(2, store.trades.getValue("t1").version)
    }

    @Test
    fun `a newer change replaces an unsent write and keeps its place and base version`() {
        val unsent = OutboxEntity(seq = 7, kind = WriteKind.TradePut, entityId = "t1", payload = "old", baseVersion = 3, createdAtMillis = 1)
        val next = Coalesce.next(unsent, WriteKind.TradePut, "t1", "new", baseVersion = 9, now = 2)
        assertEquals(7, next.seq)
        assertEquals("new", next.payload)
        assertEquals(3L, next.baseVersion)

        val fresh = Coalesce.next(null, WriteKind.TradePut, "t1", "new", baseVersion = 9, now = 2)
        assertEquals(0, fresh.seq)
        assertEquals(9L, fresh.baseVersion)
        assertEquals(WriteState.Pending, fresh.state)
    }

    @Test
    fun `screenshots go up after their trade - upload URL, PUT with the signed type, confirm`() = runTest {
        val file = File.createTempFile("shot", ".png").apply { writeBytes(byteArrayOf(1, 2, 3)); deleteOnExit() }
        store.trades["t1"] = trade("t1").toEntity(SyncState.Synced, localOnly = false)
        store.shots["s1"] = localShot("s1", "t1", file.path)

        assertEquals(Drain.Done, outbox.sendScreenshots())

        assertEquals(listOf("upload-url s1", "PUT https://r2/upload/s1", "confirm s1"), gateway.calls)
        assertEquals(listOf("image/png"), gateway.contentTypes)
        assertEquals(UploadState.Ready, store.shots.getValue("s1").upload)
        assertEquals("https://r2/s1", store.shots.getValue("s1").remoteUrl)
    }

    @Test
    fun `screenshots of a trade the server hasn't had yet wait for it, without asking for a retry of their own`() = runTest {
        store.trades["t1"] = trade("t1").toEntity(SyncState.Pending, localOnly = true)
        store.shots["s1"] = localShot("s1", "t1", "/nowhere")
        assertEquals(Drain.Done, outbox.sendScreenshots())
        assertTrue(gateway.calls.isEmpty())
        assertEquals(UploadState.Local, store.shots.getValue("s1").upload)
    }

    @Test
    fun `an upload cut off after the bytes went up resumes at confirm`() = runTest {
        val file = File.createTempFile("shot", ".png").apply { writeBytes(byteArrayOf(1)); deleteOnExit() }
        store.trades["t1"] = trade("t1").toEntity(SyncState.Synced, localOnly = false)
        store.shots["s1"] = localShot("s1", "t1", file.path)
        gateway.confirm = { Outcome.Retry("timeout", connection = true) }

        assertEquals(Drain.Retry, outbox.sendScreenshots())
        assertEquals(UploadState.Uploaded, store.shots.getValue("s1").upload)

        gateway.calls.clear()
        gateway.confirm = { id -> Outcome.Ok(screenshotDto(id, "t1")) }
        assertEquals(Drain.Done, outbox.sendScreenshots())
        assertEquals(listOf("confirm s1"), gateway.calls)
        assertEquals(UploadState.Ready, store.shots.getValue("s1").upload)
    }

    @Test
    fun `a screenshot moved on the phone is moved on the server after it is confirmed`() = runTest {
        val file = File.createTempFile("shot", ".png").apply { writeBytes(byteArrayOf(1)); deleteOnExit() }
        store.trades["t1"] = trade("t1").toEntity(SyncState.Synced, localOnly = false)
        store.shots["s1"] = localShot("s1", "t1", file.path, position = 0)
        gateway.confirm = { id -> Outcome.Ok(screenshotDto(id, "t1", position = 2)) } // the server put it last

        outbox.sendScreenshots()

        assertEquals("PATCH s1 label=H4 position=0", gateway.calls.last())
        assertFalse(store.shots.getValue("s1").dirty)
    }

    @Test
    fun `a screenshot the server refuses stays on the phone as failed`() = runTest {
        val file = File.createTempFile("shot", ".png").apply { writeBytes(byteArrayOf(1)); deleteOnExit() }
        store.trades["t1"] = trade("t1").toEntity(SyncState.Synced, localOnly = false)
        store.shots["s1"] = localShot("s1", "t1", file.path)
        gateway.uploadUrl = { Outcome.Refused(409, "too_many_screenshots") }

        assertEquals(Drain.Done, outbox.sendScreenshots())
        assertEquals(UploadState.Failed, store.shots.getValue("s1").upload)
    }

    @Test
    fun `reviews are sent last, and a review written offline has no If-Match`() = runTest {
        val body = JbJson.encodeToString(PutDailyReviewDto.serializer(), PutDailyReviewDto(clientUpdatedAt = "2026-12-15T20:00:00.000Z", wentWell = "patience"))
        store.outbox += OutboxEntity(seq = 1, kind = WriteKind.ReviewPut, entityId = "2026-12-15", payload = body, baseVersion = null, createdAtMillis = 1)
        localTrade("t1")
        store.outbox += putWrite(2, "t1", null)

        assertEquals(Drain.Done, outbox.sendAll())

        assertEquals("PUT /trades/t1 If-Match=null clientUpdatedAt=2026-12-15T09:00:00.000Z", gateway.calls.first())
        assertEquals("PUT /reviews/2026-12-15 If-Match=null", gateway.calls.last())
        assertTrue(store.outbox.isEmpty())
        assertNull(store.reviews.getValue("2026-12-15").wentWell)
    }

    @Test
    fun `the preview is compared with the server's numbers and a difference is logged`() = runTest {
        store.trades["t1"] = trade("t1").copy(riskAmount = "50.00").toEntity(SyncState.Pending, localOnly = true)
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { id, _, _ -> Outcome.Ok(trade(id).copy(riskAmount = "49.99")) }
        outbox.sendTrades()
        assertTrue(logs.single(), logs.single().contains("riskAmount 50.00 on the phone, 49.99 on the server"))
    }

    // ---- Issue #3: no single item blocks the others or the later steps ----

    private fun reviewWrite(seq: Long, date: String) = OutboxEntity(
        seq = seq, kind = WriteKind.ReviewPut, entityId = date, createdAtMillis = seq, baseVersion = null,
        payload = JbJson.encodeToString(PutDailyReviewDto.serializer(), PutDailyReviewDto(clientUpdatedAt = "2026-12-15T20:00:00.000Z")),
    )

    private fun shotFile() = File.createTempFile("shot", ".png").apply { writeBytes(byteArrayOf(1)); deleteOnExit() }

    @Test
    fun `a new trade refused for good leaves its screenshots waiting, and the reviews still go and the run is done`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        store.outbox += reviewWrite(2, "2026-12-15")
        store.shots["s1"] = localShot("s1", "t1", shotFile().path)
        gateway.putTrade = { _, _, _ -> Outcome.Refused(422, "validation_failed") }

        assertEquals(Drain.Done, outbox.sendAll())

        assertEquals(SyncState.Failed, store.trades.getValue("t1").sync)
        assertEquals("its screenshot is neither sent nor dropped", UploadState.Local, store.shots.getValue("s1").upload)
        assertFalse(gateway.calls.any { it.startsWith("upload-url") })
        assertEquals("PUT /reviews/2026-12-15 If-Match=null", gateway.calls.last())

        gateway.calls.clear()
        assertEquals("the next run has nothing to retry", Drain.Done, Outbox(gateway, store).sendAll())
        assertTrue(gateway.calls.isEmpty())
    }

    @Test
    fun `a presigned URL answered 403 is fetched afresh once, and the upload goes through`() = runTest {
        store.trades["t1"] = trade("t1").toEntity(SyncState.Synced, localOnly = false)
        store.shots["s1"] = localShot("s1", "t1", shotFile().path)
        var puts = 0
        gateway.putBytes = { if (++puts == 1) Outcome.Refused(403, null) else Outcome.Ok(Unit) }

        assertEquals(Drain.Done, outbox.sendScreenshots())

        assertEquals(listOf("upload-url s1", "PUT https://r2/upload/s1", "upload-url s1", "PUT https://r2/upload/s1", "confirm s1"), gateway.calls)
        assertEquals(UploadState.Ready, store.shots.getValue("s1").upload)
    }

    @Test
    fun `a presigned URL answered 403 twice marks the screenshot failed, and the next one still goes`() = runTest {
        store.trades["t1"] = trade("t1").toEntity(SyncState.Synced, localOnly = false)
        store.shots["s1"] = localShot("s1", "t1", shotFile().path)
        store.shots["s2"] = localShot("s2", "t1", shotFile().path, position = 1)
        gateway.putBytes = { url -> if (url.endsWith("s1")) Outcome.Refused(403, null) else Outcome.Ok(Unit) }

        assertEquals(Drain.Done, outbox.sendScreenshots())

        assertEquals(2, gateway.calls.count { it == "upload-url s1" })
        assertEquals(UploadState.Failed, store.shots.getValue("s1").upload)
        assertEquals(UploadState.Ready, store.shots.getValue("s2").upload)

        gateway.calls.clear()
        assertEquals("a failed screenshot is not tried again", Drain.Done, Outbox(gateway, store).sendScreenshots())
        assertTrue(gateway.calls.isEmpty())
    }

    @Test
    fun `a write sent and put back counts one attempt`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { _, _, _ -> Outcome.Retry("http 502") }

        outbox.sendTrades()
        assertEquals(1, store.outbox.single().attempts)
        Outbox(gateway, store).sendTrades()
        assertEquals(2, store.outbox.single().attempts)
    }

    @Test
    fun `a write that keeps failing with a 5xx doesn't hold up the screenshots or reviews`() = runTest {
        localTrade("t1", version = 3, localOnly = false)
        store.outbox += putWrite(1, "t1", 3)
        store.outbox += reviewWrite(2, "2026-12-15")
        store.trades["t2"] = trade("t2").toEntity(SyncState.Synced, localOnly = false)
        store.shots["s1"] = localShot("s1", "t2", shotFile().path)
        gateway.putTrade = { _, _, _ -> Outcome.Retry("http 502") }

        assertEquals(Drain.Retry, outbox.sendAll())

        assertNull(outbox.halt)
        assertEquals(UploadState.Ready, store.shots.getValue("s1").upload)
        assertEquals("PUT /reviews/2026-12-15 If-Match=null", gateway.calls.last())
    }

    @Test
    fun `a 429 stops the run where it is and keeps the server's wait`() = runTest {
        localTrade("t1"); localTrade("t2")
        store.outbox += putWrite(1, "t1", null)
        store.outbox += putWrite(2, "t2", null)
        store.outbox += reviewWrite(3, "2026-12-15")
        gateway.putTrade = { _, _, _ -> Outcome.Retry("too_many_requests", retryAfterMillis = 30_000) }

        assertEquals(Drain.Retry, outbox.sendAll())

        assertEquals("nothing else is called", 1, gateway.calls.size)
        assertEquals(30_000L, outbox.retryAfterMillis)
        assertTrue(store.outbox.all { it.state == WriteState.Pending })
    }

    @Test
    fun `no connection stops the later steps too`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        store.outbox += reviewWrite(2, "2026-12-15")
        gateway.putTrade = { _, _, _ -> Outcome.Retry("timeout", connection = true) }

        assertEquals(Drain.Retry, outbox.sendAll())
        assertEquals(1, gateway.calls.size)
        assertNull(outbox.retryAfterMillis)
    }

    // ---- Issue #4: lost edits and false conflicts ----

    private fun reviewPut(wentWell: String) =
        JbJson.encodeToString(PutDailyReviewDto.serializer(), PutDailyReviewDto(clientUpdatedAt = "2026-12-15T20:00:00.000Z", wentWell = wentWell))

    @Test
    fun `a save merged into a write after it was read is sent with it, not the older copy`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null, notes = "first")
        store.beforeClaim = { store.save(putWrite(0, "t1", null, notes = "second")) }
        val sent = mutableListOf<String?>()
        gateway.putTrade = { id, body, _ -> sent += body.notes; Outcome.Ok(trade(id, version = 1, notes = body.notes)) }

        outbox.sendTrades()

        assertEquals(listOf<String?>("second"), sent)
        assertEquals("second", store.trades.getValue("t1").body.notes)
        assertTrue(store.outbox.isEmpty())
    }

    @Test
    fun `a save while a trade write is on its way becomes a new write, sent after it against the new version`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null, notes = "first")
        val sent = mutableListOf<String>()
        gateway.putTrade = { id, body, ifMatch ->
            sent += "${body.notes} If-Match=$ifMatch"
            if (body.notes == "first") {
                store.save(putWrite(0, "t1", null, notes = "second"))
                store.trades["t1"] = store.trades.getValue("t1").copy(body = trade("t1", notes = "second"))
            }
            Outcome.Ok(trade(id, version = (ifMatch ?: 0) + 1, notes = body.notes))
        }

        outbox.sendTrades()

        assertEquals(listOf("first If-Match=null", "second If-Match=1"), sent)
        val row = store.trades.getValue("t1")
        assertEquals("second", row.body.notes)
        assertEquals(2, row.version)
        assertTrue(store.outbox.isEmpty())
    }

    @Test
    fun `the phone keeps the newer save while the older write's answer comes back`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null, notes = "first")
        gateway.putTrade = { id, body, ifMatch ->
            if (body.notes == "first") {
                store.save(putWrite(0, "t1", null, notes = "second"))
                store.trades["t1"] = store.trades.getValue("t1").copy(body = trade("t1", notes = "second"))
                Outcome.Ok(trade(id, version = 1, notes = "first"))
            } else Outcome.Retry("http 502")
        }

        outbox.sendTrades()

        val row = store.trades.getValue("t1")
        assertEquals("the server's answer to the first doesn't replace the second", "second", row.body.notes)
        assertFalse(row.localOnly)
        assertEquals(1L, store.outbox.single().baseVersion)
    }

    @Test
    fun `a save while a review is on its way becomes a new write, sent after it against the new version`() = runTest {
        store.outbox += OutboxEntity(seq = 1, kind = WriteKind.ReviewPut, entityId = "2026-12-15", payload = reviewPut("first"), baseVersion = null, createdAtMillis = 1)
        val sent = mutableListOf<String>()
        gateway.putReview = { date, body, ifMatch ->
            sent += "${body.wentWell} If-Match=$ifMatch"
            if (body.wentWell == "first") store.save(OutboxEntity(kind = WriteKind.ReviewPut, entityId = date, payload = reviewPut("second"), baseVersion = null, createdAtMillis = 2))
            Outcome.Ok(review(date).copy(version = (ifMatch ?: 0) + 1, wentWell = body.wentWell))
        }

        outbox.sendReviews()

        assertEquals(listOf("first If-Match=null", "second If-Match=1"), sent)
        assertEquals("second", store.reviews.getValue("2026-12-15").wentWell)
    }

    @Test
    fun `after a retry, the same trade's later writes wait for the next run, and the others still go`() = runTest {
        localTrade("t1"); localTrade("t2")
        store.outbox += putWrite(1, "t1", null, notes = "first")
        store.outbox += putWrite(2, "t1", null, notes = "second")
        store.outbox += putWrite(3, "t2", null)
        var failT1 = true
        gateway.putTrade = { id, _, ifMatch ->
            if (id == "t1" && failT1) Outcome.Retry("http 502") else Outcome.Ok(trade(id, version = (ifMatch ?: 0) + 1))
        }

        assertEquals(Drain.Retry, outbox.sendTrades())

        assertEquals(listOf("PUT /trades/t1 If-Match=null", "PUT /trades/t2 If-Match=null"), gateway.calls.map { it.substringBefore(" clientUpdatedAt") })
        assertEquals(listOf(1L, 2L), store.outbox.map { it.seq })

        // The next run: the first goes, then the second against the version it got back. No conflict.
        gateway.calls.clear()
        failT1 = false
        assertEquals(Drain.Done, Outbox(gateway, store).sendTrades())
        assertEquals(listOf("PUT /trades/t1 If-Match=null", "PUT /trades/t1 If-Match=1"), gateway.calls.map { it.substringBefore(" clientUpdatedAt") })
        assertTrue(store.notes.isEmpty())
    }

    @Test
    fun `after a retry, a trade's delete waits for the next run too`() = runTest {
        localTrade("t1", version = 3, localOnly = false)
        store.outbox += putWrite(1, "t1", 3)
        store.outbox += OutboxEntity(seq = 2, kind = WriteKind.TradeDelete, entityId = "t1", payload = "", baseVersion = 3, createdAtMillis = 2)
        gateway.putTrade = { _, _, _ -> Outcome.Retry("http 502") }

        outbox.sendTrades()

        assertEquals(1, gateway.calls.size)
    }

    @Test
    fun `after a retry, the same day's later review waits for the next run`() = runTest {
        store.outbox += OutboxEntity(seq = 1, kind = WriteKind.ReviewPut, entityId = "2026-12-15", payload = reviewPut("a"), baseVersion = null, createdAtMillis = 1)
        store.outbox += OutboxEntity(seq = 2, kind = WriteKind.ReviewPut, entityId = "2026-12-15", payload = reviewPut("b"), baseVersion = null, createdAtMillis = 2)
        store.outbox += OutboxEntity(seq = 3, kind = WriteKind.ReviewPut, entityId = "2026-12-16", payload = reviewPut("c"), baseVersion = null, createdAtMillis = 3)
        gateway.putReview = { date, _, _ -> if (date == "2026-12-15") Outcome.Retry("http 502") else Outcome.Ok(review(date)) }

        outbox.sendReviews()

        assertEquals(listOf("PUT /reviews/2026-12-15 If-Match=null", "PUT /reviews/2026-12-16 If-Match=null"), gateway.calls)
    }

    @Test
    fun `deleting a trade made on the phone that never left drops its writes and tells the server nothing`() {
        val t = trade("t1", 0).toEntity(SyncState.Pending, localOnly = true)
        val plan = TradeDeletion.plan(t, listOf(putWrite(1, "t1", null)), now = 5)
        assertEquals(listOf(1L), plan.drop.map { it.seq })
        assertNull(plan.queue)
    }

    @Test
    fun `deleting a trade made on the phone while its create is on its way queues the delete after it`() {
        val t = trade("t1", 0).toEntity(SyncState.Pending, localOnly = true)
        val sent = putWrite(1, "t1", null).copy(state = WriteState.Sent)
        val plan = TradeDeletion.plan(t, listOf(sent, putWrite(2, "t1", null)), now = 5)
        assertEquals("the sent create is left alone", listOf(2L), plan.drop.map { it.seq })
        assertEquals(WriteKind.TradeDelete, plan.queue!!.kind)
        assertNull("the create's answer gives it the version", plan.queue!!.baseVersion)
    }

    @Test
    fun `deleting a synced trade leaves a write on its way alone and queues the delete with its version`() {
        val t = trade("t1", 4).toEntity(SyncState.Pending, localOnly = false)
        val sent = putWrite(1, "t1", 4).copy(state = WriteState.Sent)
        val plan = TradeDeletion.plan(t, listOf(sent, putWrite(2, "t1", 4)), now = 5)
        assertEquals(listOf(2L), plan.drop.map { it.seq })
        assertEquals(4L, plan.queue!!.baseVersion)
    }

    @Test
    fun `a trade made on the phone and deleted while its create was on its way doesn't come back`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { id, _, _ ->
            // The user deletes it now, as Journal.deleteTrade does.
            val plan = TradeDeletion.plan(store.trades.getValue(id), store.outbox.filter { it.entityId == id }, now = 9)
            store.outbox.removeAll { w -> plan.drop.any { it.seq == w.seq } }
            store.outbox += plan.queue!!.copy(seq = 2)
            store.trades.remove(id)
            Outcome.Ok(trade(id, version = 1))
        }

        assertEquals(Drain.Done, outbox.sendTrades())

        assertEquals("DELETE /trades/t1 If-Match=1", gateway.calls.last())
        assertFalse(store.trades.containsKey("t1"))
        assertTrue(store.outbox.isEmpty())
    }

    // ---- Issue #6: failed writes, review conflicts, skipped sync pages ----

    private fun reviewWriteOf(seq: Long, date: String, text: String) = OutboxEntity(
        seq = seq, kind = WriteKind.ReviewPut, entityId = date, payload = reviewPut(text), baseVersion = 1, createdAtMillis = seq,
    )

    @Test
    fun `a refused change to a synced trade fetches the server's copy, which wins, and keeps the change as a note`() = runTest {
        localTrade("t1", version = 4, localOnly = false)
        store.outbox += putWrite(1, "t1", 4, notes = "closed offline")
        gateway.putTrade = { _, _, _ -> Outcome.Refused(422, "exit_after_now") }

        assertEquals(Drain.Done, outbox.sendTrades())

        assertEquals("GET /trades/t1", gateway.calls.last())
        val row = store.trades.getValue("t1")
        assertEquals(9, row.version)
        assertEquals(SyncState.Synced, row.sync)
        assertTrue(store.outbox.isEmpty())
        assertTrue(store.notes.single().second.contains("closed offline"))
    }

    @Test
    fun `a failed write whose server copy can't be fetched yet is fetched on a later run`() = runTest {
        localTrade("t1", version = 4, localOnly = false)
        store.outbox += putWrite(1, "t1", 4).copy(state = WriteState.Failed) // left by an older version of the app
        gateway.getTrade = { Outcome.Retry("http 502") }

        assertEquals(Drain.Retry, outbox.sendTrades())
        assertEquals(WriteState.Failed, store.outbox.single().state)

        gateway.getTrade = { id -> Outcome.Ok(trade(id, version = 9)) }
        assertEquals(Drain.Done, Outbox(gateway, store).sendTrades())
        assertTrue(store.outbox.isEmpty())
        assertEquals(9, store.trades.getValue("t1").version)
    }

    @Test
    fun `a synced trade deleted on the server meanwhile is dropped when its failed write is resolved`() = runTest {
        localTrade("t1", version = 4, localOnly = false)
        store.outbox += putWrite(1, "t1", 4)
        gateway.putTrade = { _, _, _ -> Outcome.Refused(422, "x") }
        gateway.getTrade = { Outcome.Refused(404, "not_found") }

        outbox.sendTrades()

        assertFalse(store.trades.containsKey("t1"))
        assertTrue(store.outbox.isEmpty())
    }

    @Test
    fun `a trade made on the phone and refused stays, failed, with nothing fetched`() = runTest {
        localTrade("t1")
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { _, _, _ -> Outcome.Refused(422, "x") }

        outbox.sendTrades()

        assertEquals(SyncState.Failed, store.trades.getValue("t1").sync)
        assertEquals(WriteState.Failed, store.outbox.single().state)
        assertFalse(gateway.calls.any { it.startsWith("GET") })
    }

    @Test
    fun `a refused write's later writes for the same trade are folded into it, not sent`() = runTest {
        localTrade("t1"); localTrade("t2")
        store.outbox += putWrite(1, "t1", null, notes = "first")
        store.outbox += putWrite(2, "t1", null, notes = "second")
        store.outbox += putWrite(3, "t2", null)
        gateway.putTrade = { id, _, _ -> if (id == "t1") Outcome.Refused(422, "x") else Outcome.Ok(trade(id)) }

        outbox.sendTrades()

        assertEquals(1, gateway.calls.count { it.startsWith("PUT /trades/t1") })
        val failed = store.outbox.single()
        assertEquals(1L, failed.seq)
        assertEquals(WriteState.Failed, failed.state)
        assertTrue("a retry sends the newest change", failed.payload.contains("second"))
        assertEquals(SyncState.Synced, store.trades.getValue("t2").sync)
    }

    @Test
    fun `a trade deleted on the phone while its refused create was on its way leaves nothing behind`() = runTest {
        store.outbox += putWrite(1, "t1", null)
        gateway.putTrade = { _, _, _ -> Outcome.Refused(422, "x") }
        outbox.sendTrades()
        assertTrue(store.outbox.isEmpty())
    }

    @Test
    fun `a 409 without the server's copy fetches the trade by id`() = runTest {
        localTrade("t1", version = 4, localOnly = false)
        store.outbox += putWrite(1, "t1", 4, notes = "mine")
        gateway.putTrade = { _, _, _ -> Outcome.Conflict(null) }

        outbox.sendTrades()

        assertEquals("GET /trades/t1", gateway.calls.last())
        assertEquals(9, store.trades.getValue("t1").version)
        assertTrue(store.notes.single().second.contains("mine"))
        assertTrue(store.outbox.isEmpty())
    }

    @Test
    fun `a review 409 keeps the server's review and the phone's text as a note`() = runTest {
        store.reviews["2026-12-15"] = review("2026-12-15")
        store.outbox += reviewWriteOf(1, "2026-12-15", "mine")
        gateway.putReview = { date, _, _ -> Outcome.Conflict(review(date).copy(version = 3, wentWell = "theirs")) }

        assertEquals(Drain.Done, outbox.sendReviews())

        assertEquals("theirs", store.reviews.getValue("2026-12-15").wentWell)
        val (date, local) = store.reviewNotes.single()
        assertEquals("2026-12-15", date)
        assertTrue(local.contains("mine"))
        assertTrue(store.outbox.isEmpty())
    }

    @Test
    fun `a review 409 without the server's copy fetches the review`() = runTest {
        store.reviews["2026-12-15"] = review("2026-12-15")
        store.outbox += reviewWriteOf(1, "2026-12-15", "mine")
        gateway.putReview = { _, _, _ -> Outcome.Conflict(null) }

        outbox.sendReviews()

        assertEquals("GET /reviews/2026-12-15", gateway.calls.last())
        assertEquals("server", store.reviews.getValue("2026-12-15").wentWell)
        assertTrue(store.reviewNotes.single().second.contains("mine"))
    }

    @Test
    fun `a refused change to a synced review fetches the server's, and keeps the phone's as a note`() = runTest {
        store.reviews["2026-12-15"] = review("2026-12-15")
        store.outbox += reviewWriteOf(1, "2026-12-15", "mine")
        gateway.putReview = { _, _, _ -> Outcome.Refused(422, "x") }

        assertEquals(Drain.Done, outbox.sendReviews())

        assertEquals("server", store.reviews.getValue("2026-12-15").wentWell)
        assertEquals(1, store.reviewNotes.size)
        assertTrue(store.outbox.isEmpty())
    }

    @Test
    fun `a review written on the phone and refused stays failed`() = runTest {
        store.reviews["2026-12-15"] = review("2026-12-15")
        store.localReviews += "2026-12-15"
        store.outbox += reviewWriteOf(1, "2026-12-15", "mine")
        gateway.putReview = { _, _, _ -> Outcome.Refused(422, "x") }

        outbox.sendReviews()

        assertEquals(WriteState.Failed, store.outbox.single().state)
        assertFalse(gateway.calls.any { it.startsWith("GET") })
    }
}
