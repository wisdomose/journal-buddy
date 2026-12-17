package com.wisdomose.journalbuddy.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wisdomose.journalbuddy.api.models.PutDailyReviewDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.data.journal.Journal
import com.wisdomose.journalbuddy.data.journal.SaveRefused
import com.wisdomose.journalbuddy.data.journal.TradeEdits
import com.wisdomose.journalbuddy.data.sync.Outcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The outbox's bookkeeping in Room: an attempt is counted once and only the state changes (issue #3); a
 * write is claimed atomically, a save during a send is a new write, and a delete leaves a sent write
 * alone (issue #4).
 */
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
        store.claim(w)
        store.backToPending(w, "http 502")
        val row = dao.outboxNow().single()
        assertEquals(1, row.attempts)
        assertEquals(WriteState.Pending, row.state)
        assertEquals("http 502", row.lastError)

        store.claim(row)
        store.markFailed(row, "validation_failed")
        val failed = dao.writesFor("2026-12-15").single()
        assertEquals(2, failed.attempts)
        assertEquals(WriteState.Failed, failed.state)
    }

    @Test fun aStaleCopyDoesNotOverwriteTheRow() = runBlocking {
        val stale = write("v1")
        dao.upsertWrite(stale.copy(payload = "v2")) // a newer change merged into the same row
        assertEquals("the claim hands back what is stored now", "v2", store.claim(stale)!!.payload)
        store.backToPending(stale, "http 502")
        assertEquals("v2", dao.outboxNow().single().payload)
    }

    @Test fun aRemovedWriteStaysRemoved() = runBlocking {
        val w = write()
        store.claim(w)
        store.remove(w)
        assertNull(store.claim(w))
        store.backToPending(w, "http 502")
        store.markFailed(w, "x")
        assertTrue(dao.writesFor("2026-12-15").isEmpty())
    }

    /** The server, for the direct edits and deletes of synced trades (issue #5); nothing else is called. */
    private inner class Server : com.wisdomose.journalbuddy.data.sync.Gateway {
        var delete: Outcome<Unit> = Outcome.Ok(Unit)
        var put: Outcome<TradeDto> = Outcome.Retry("unset")
        val calls = mutableListOf<String>()
        override suspend fun putTrade(id: String, body: com.wisdomose.journalbuddy.api.models.PutTradeDto, ifMatch: Long?): Outcome<TradeDto> { calls += "PUT $id $ifMatch"; return put }
        override suspend fun deleteTrade(id: String, ifMatch: Long?): Outcome<Unit> { calls += "DELETE $id $ifMatch"; return delete }
        override suspend fun getTrade(id: String) = error("not used")
        override suspend fun getReview(date: String) = error("not used")
        override suspend fun uploadUrl(tradeId: String, request: com.wisdomose.journalbuddy.api.models.ScreenshotUploadRequestDto) = error("not used")
        override suspend fun putBytes(url: String, file: java.io.File, contentType: String) = error("not used")
        override suspend fun confirmScreenshot(tradeId: String, id: String) = error("not used")
        override suspend fun updateScreenshot(tradeId: String, id: String, label: String?, position: Long?) = error("not used")
        override suspend fun deleteScreenshot(tradeId: String, id: String) = error("not used")
        override suspend fun putReview(date: String, body: PutDailyReviewDto, ifMatch: Long?) = error("not used")
        override suspend fun sync(since: String?) = error("not used")
        override suspend fun fxRates(from: String, to: String) = error("not used")
        override suspend fun me() = error("not used")
    }

    private val server = Server()
    private val journal = Journal(db, kick = {}, edits = TradeEdits(server, store) {})

    @Test fun aFailedWriteCannotBeClaimed() = runBlocking {
        val w = write()
        store.claim(w)
        store.markFailed(w, "x")
        assertNull(store.claim(w))
    }

    @Test fun aSaveWhileAReviewIsOnItsWayIsANewWrite() = runBlocking {
        val date = java.time.LocalDate.parse("2026-12-15")
        journal.saveReview(date, PutDailyReviewDto(clientUpdatedAt = "2026-12-15T20:00:00.000Z", wentWell = "first"), online = true)
        val first = dao.outboxNow().single()
        val claimed = store.claim(first)!!

        journal.saveReview(date, PutDailyReviewDto(clientUpdatedAt = "2026-12-15T20:01:00.000Z", wentWell = "second"), online = true)

        val rows = dao.writesFor("2026-12-15")
        assertEquals(2, rows.size)
        assertEquals("the sent one is untouched", claimed, rows.first())
        assertEquals(WriteState.Pending, rows.last().state)
        assertTrue(rows.last().payload.contains("second"))
    }

    @Test fun aSaveBeforeTheClaimGoesWithIt() = runBlocking {
        val date = java.time.LocalDate.parse("2026-12-15")
        journal.saveReview(date, PutDailyReviewDto(clientUpdatedAt = "2026-12-15T20:00:00.000Z", wentWell = "first"), online = true)
        val read = dao.outboxNow().single()
        journal.saveReview(date, PutDailyReviewDto(clientUpdatedAt = "2026-12-15T20:01:00.000Z", wentWell = "second"), online = true)
        assertTrue(store.claim(read)!!.payload.contains("second"))
        assertEquals(1, dao.writesFor("2026-12-15").size)
    }

    @Test fun deletingAPhoneTradeWhileItsCreateIsOnItsWayQueuesTheDelete() = runBlocking {
        dao.upsertTrades(listOf(trade("t1", 0).toEntity(SyncState.Pending, localOnly = true)))
        val create = dao.upsertWrite(OutboxEntity(kind = WriteKind.TradePut, entityId = "t1", payload = "{}", baseVersion = null, createdAtMillis = 1))
        store.claim(dao.writeNow(create)!!)

        journal.deleteTrade(dao.tradeNow("t1")!!, online = true)

        val rows = dao.writesFor("t1")
        assertEquals(listOf(WriteKind.TradePut, WriteKind.TradeDelete), rows.map { it.kind })
        assertEquals(WriteState.Sent, rows.first().state)
        assertNull(rows.last().baseVersion)
        assertNull(dao.tradeNow("t1"))
    }

    @Test fun deletingAPhoneTradeThatNeverLeftTellsTheServerNothing() = runBlocking {
        dao.upsertTrades(listOf(trade("t1", 0).toEntity(SyncState.Pending, localOnly = true)))
        dao.upsertWrite(OutboxEntity(kind = WriteKind.TradePut, entityId = "t1", payload = "{}", baseVersion = null, createdAtMillis = 1))

        journal.deleteTrade(dao.tradeNow("t1")!!, online = true)

        assertTrue(dao.writesFor("t1").isEmpty())
    }

    @Test fun deletingASyncedTradeCallsTheServerAndDropsItWithItsWrites() = runBlocking {
        dao.upsertTrades(listOf(trade("t1", 4).toEntity(SyncState.Pending, localOnly = false)))
        dao.upsertWrite(OutboxEntity(kind = WriteKind.TradePut, entityId = "t1", payload = "{}", baseVersion = 4, createdAtMillis = 1))

        journal.deleteTrade(dao.tradeNow("t1")!!, online = true)

        assertEquals(listOf("DELETE t1 4"), server.calls)
        assertNull(dao.tradeNow("t1"))
        assertTrue(dao.writesFor("t1").isEmpty())
    }

    @Test fun deletingASyncedTradeOfflineQueuesNothing() = runBlocking {
        dao.upsertTrades(listOf(trade("t1", 4).toEntity(SyncState.Synced, localOnly = false)))
        server.delete = Outcome.Retry("timeout", connection = true)

        val reason = try { journal.deleteTrade(dao.tradeNow("t1")!!, online = true); null } catch (e: SaveRefused) { e.reason }

        assertEquals(SaveRefused.Reason.Offline, reason)
        assertEquals(SyncState.Synced, dao.tradeNow("t1")!!.sync)
        assertTrue(dao.outboxNow().isEmpty())
    }

    @Test fun anEditedTradeDropsUnsentWritesAndKeepsOneOnItsWay() = runBlocking {
        dao.upsertTrades(listOf(trade("t1", 4).toEntity(SyncState.Pending, localOnly = false)))
        val sent = dao.upsertWrite(OutboxEntity(kind = WriteKind.TradePut, entityId = "t1", payload = "{}", baseVersion = 4, createdAtMillis = 1))
        store.claim(dao.writeNow(sent)!!)
        dao.upsertWrite(OutboxEntity(kind = WriteKind.TradePut, entityId = "t1", payload = "{}", baseVersion = 4, createdAtMillis = 2))

        store.tradeSaved(trade("t1", 6))

        assertEquals(listOf(sent), dao.writesFor("t1").map { it.seq })
        assertEquals(6, dao.tradeNow("t1")!!.version)
        // The write on its way comes back with an older version: it doesn't replace the edit.
        store.tradeConfirmed(dao.writeNow(sent)!!, trade("t1", 5))
        assertEquals(6, dao.tradeNow("t1")!!.version)
        assertTrue(dao.writesFor("t1").isEmpty())
    }

    @Test fun aConflictOnAnEditKeepsTheNoteAndTheServerCopy() = runBlocking {
        dao.upsertTrades(listOf(trade("t1", 4).toEntity(SyncState.Synced, localOnly = false)))
        store.tradeSaveConflict("t1", "{\"notes\":\"mine\"}", trade("t1", 7))
        assertEquals(7, dao.tradeNow("t1")!!.version)
        assertEquals(1, db.query("SELECT * FROM conflict_notes WHERE tradeId = 't1'", null).use { it.count })
    }

    // ---- Issue #6 ----

    @Test fun retryPutsAFailedTradeAndItsScreenshotsBackInTheOutbox() = runBlocking {
        dao.upsertTrades(listOf(trade("t1", 0).toEntity(SyncState.Failed, localOnly = true)))
        dao.upsertWrite(OutboxEntity(kind = WriteKind.TradePut, entityId = "t1", payload = "{}", baseVersion = null, state = WriteState.Failed, lastError = "x", createdAtMillis = 1))
        val file = java.io.File.createTempFile("shot", ".png").apply { writeBytes(byteArrayOf(1)); deleteOnExit() }
        dao.upsertScreenshots(listOf(ScreenshotEntity("s1", "t1", 0, null, "image/png", 1, 1, 1, file.path, null, UploadState.Failed, 0)))

        journal.retryTrade("t1")

        assertEquals(WriteState.Pending, dao.writesFor("t1").single().state)
        assertNull(dao.writesFor("t1").single().lastError)
        assertEquals(SyncState.Pending, dao.tradeNow("t1")!!.sync)
        assertEquals(UploadState.Local, dao.screenshotNow("s1")!!.upload)
    }

    @Test fun refusingAWriteFoldsTheItemsLaterWritesIntoIt() = runBlocking {
        val first = write("v1")
        val second = dao.upsertWrite(OutboxEntity(kind = WriteKind.ReviewPut, entityId = "2026-12-15", payload = "v2", baseVersion = null, createdAtMillis = 2))
        store.claim(first)

        store.markFailed(first, "x")

        val rows = dao.writesFor("2026-12-15")
        assertEquals(listOf(first.seq), rows.map { it.seq })
        assertEquals("v2", rows.single().payload)
        assertNull(dao.writeNow(second))
    }

    @Test fun aSaveAfterARefusalIsTheRetry() = runBlocking {
        val date = java.time.LocalDate.parse("2026-12-15")
        journal.saveReview(date, PutDailyReviewDto(clientUpdatedAt = "2026-12-15T20:00:00.000Z", wentWell = "first"), online = true)
        val w = store.claim(dao.outboxNow().single())!!
        store.markFailed(w, "x")

        journal.saveReview(date, PutDailyReviewDto(clientUpdatedAt = "2026-12-15T20:01:00.000Z", wentWell = "second"), online = true)

        val row = dao.writesFor("2026-12-15").single()
        assertEquals(w.seq, row.seq)
        assertEquals(WriteState.Pending, row.state)
        assertTrue(row.payload.contains("second"))
    }

    @Test fun aReviewConflictKeepsTheServersReviewAndTheNote() = runBlocking {
        val w = write("{\"wentWell\":\"mine\"}")
        store.reviewConflict(w, com.wisdomose.journalbuddy.api.models.DailyReviewDto(
            date = "2026-12-15", exists = true, version = 3, planBias = null, planNews = null, planLimits = null, wentWell = "theirs",
            wentWrong = null, doDifferently = null, sleep = null, focus = null, patience = null, reviewedAt = null,
            clientUpdatedAt = null, day = com.wisdomose.journalbuddy.api.models.ReviewDayDto(trades = 0, closed = 0, netR = "0", tradeIds = emptyList()),
        ))
        assertEquals("theirs", dao.reviewNow("2026-12-15")!!.body.wentWell)
        assertTrue(dao.writesFor("2026-12-15").isEmpty())
        assertEquals(1, db.query("SELECT * FROM review_notes WHERE date = '2026-12-15'", null).use { it.count })
    }

    private fun trade(id: String, version: Long) = TradeDto(
        id = id, version = version, accountId = "acc", accountName = "IC Markets", accountCurrency = "USD",
        instrumentId = "eurusd", symbol = "EURUSD", setupId = null, setupName = null, variantId = null, variantKey = null,
        variantName = null, direction = TradeDto.Direction.long, status = TradeDto.Status.open, entryPrice = "1.1",
        stopPrice = "1.095", stopPriceInitial = "1.095", targetPrice = "1.11", exitPrice = null, propertySize = "0.1",
        openedAt = "2026-12-15T08:00:00.000Z", closedAt = null, tradingDay = "2026-12-15", session = TradeDto.Session.london,
        commission = "0", swapFunding = "0", leverage = null, source = TradeDto.Source.manual, externalId = null,
        brokerPnl = null, fxRateUsed = "1", riskMode = TradeDto.RiskMode.pct, riskValue = "0.5", riskAmount = "50.00",
        plannedR = "2.00", realizedR = null, stopPips = "50.0", targetPips = "100.0", resultPips = null,
        grossPnl = null, netPnl = null, result = null, ruleBreaks = emptyList(), ruleChecks = emptyList(),
        exits = emptyList(), tags = emptyList(), screenshots = emptyList(), events = emptyList(), notes = null,
        clientUpdatedAt = null, createdAt = "2026-12-15T08:00:00.000Z", updatedAt = "2026-12-15T08:00:00.000Z",
        deletedAt = null,
    )
}
