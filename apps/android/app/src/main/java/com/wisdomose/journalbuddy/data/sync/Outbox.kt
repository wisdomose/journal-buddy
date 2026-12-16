package com.wisdomose.journalbuddy.data.sync

import android.util.Log
import com.wisdomose.journalbuddy.api.models.DailyReviewDto
import com.wisdomose.journalbuddy.api.models.PutDailyReviewDto
import com.wisdomose.journalbuddy.api.models.PutTradeDto
import com.wisdomose.journalbuddy.api.models.ScreenshotDto
import com.wisdomose.journalbuddy.api.models.ScreenshotUploadRequestDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.db.OutboxEntity
import com.wisdomose.journalbuddy.data.db.ScreenshotEntity
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.db.UploadState
import com.wisdomose.journalbuddy.data.db.WriteKind
import java.io.File

/** What the outbox needs from the phone's store; [RoomOutboxStore] on the phone, a fake in tests. */
interface OutboxStore {
    /** Writes not yet confirmed and not failed, oldest first. A write left `Sent` by a killed run is sent again. */
    suspend fun writes(): List<OutboxEntity>
    suspend fun markSent(write: OutboxEntity)
    suspend fun backToPending(write: OutboxEntity, error: String)
    suspend fun markFailed(write: OutboxEntity, error: String)
    suspend fun remove(write: OutboxEntity)

    /**
     * The server accepted a trade write: its copy replaces the phone's (unless a newer change is still
     * waiting, which then goes up against the server's new version), and the write is removed.
     */
    suspend fun tradeConfirmed(write: OutboxEntity, server: TradeDto)

    /** 409: the server's copy wins, the phone's version becomes a conflict note, its writes are dropped. */
    suspend fun tradeConflict(write: OutboxEntity, server: TradeDto?)

    /** The trade is gone on the server (deleted, or never the user's): drop it and its writes. */
    suspend fun tradeGone(tradeId: String)

    suspend fun trade(id: String): TradeEntity?
    suspend fun screenshotsToSend(): List<ScreenshotEntity>
    suspend fun screenshotUploaded(shot: ScreenshotEntity)
    suspend fun screenshotReady(shot: ScreenshotEntity, server: ScreenshotDto)
    suspend fun screenshotFailed(shot: ScreenshotEntity)
    suspend fun screenshotGone(id: String)

    suspend fun reviewConfirmed(write: OutboxEntity, server: DailyReviewDto)
}

/** How a run of the outbox ended. */
enum class Drain {
    /** Everything that could be sent was. */
    Done,
    /** Something is to be tried again later (no connection, a server error, no FX rate yet). */
    Retry,
    /** The session ended; the outbox waits for the next sign-in. */
    SignedOut,
}

/**
 * Sends the phone's changes, in the order PLAN.md §9 gives: trades (PUT /trades/{id} with If-Match and
 * clientUpdatedAt), then screenshots (upload URL → PUT the bytes → confirm), then reviews. Each step
 * is safe to repeat: a resent trade with the same clientUpdatedAt is a replay, asking for an upload URL
 * again gives a fresh one, and confirming twice finds the screenshot ready.
 *
 * The state of a write: pending → sent → confirmed (removed). A version conflict keeps the server's
 * copy and a note; a retryable failure puts it back to pending; a refusal marks it failed.
 */
class Outbox(private val gateway: Gateway, private val store: OutboxStore, private val log: (String) -> Unit = { Log.i("Outbox", it) }) {

    /** Writes already tried in this run: each is tried once per run, and one made meanwhile is picked up. */
    private val tried = mutableSetOf<Long>()

    private suspend fun next(vararg kinds: WriteKind): OutboxEntity? =
        store.writes().firstOrNull { it.kind in kinds && tried.add(it.seq) }

    suspend fun sendTrades(): Drain {
        var result = Drain.Done
        while (true) {
            val write = next(WriteKind.TradePut, WriteKind.TradeDelete) ?: break
            store.markSent(write)
            val outcome: Outcome<Any> = when (write.kind) {
                WriteKind.TradePut -> gateway.putTrade(write.entityId, JbJson.decodeFromString(PutTradeDto.serializer(), write.payload), write.baseVersion)
                else -> gateway.deleteTrade(write.entityId, write.baseVersion)
            }
            when (outcome) {
                is Outcome.Ok -> when (val value = outcome.value) {
                    is TradeDto -> {
                        drift(write, value)
                        store.tradeConfirmed(write, value)
                    }
                    else -> store.tradeGone(write.entityId)
                }
                is Outcome.Conflict -> store.tradeConflict(write, outcome.current as? TradeDto)
                is Outcome.Retry -> {
                    store.backToPending(write, outcome.reason)
                    result = Drain.Retry
                    if (outcome.connection) return Drain.Retry
                }
                is Outcome.Refused -> when {
                    // Deleting what is already gone, or a trade that isn't the user's: nothing to keep.
                    write.kind == WriteKind.TradeDelete && outcome.status == 404 -> store.tradeGone(write.entityId)
                    else -> store.markFailed(write, outcome.code ?: "http ${outcome.status}")
                }
                Outcome.SignedOut -> {
                    store.backToPending(write, "signed out")
                    return Drain.SignedOut
                }
            }
        }
        return result
    }

    suspend fun sendScreenshots(): Drain {
        var result = Drain.Done
        for (write in store.writes()) {
            if (write.kind != WriteKind.ScreenshotRemove) continue
            val tradeId = write.parentId ?: continue
            when (val outcome = gateway.deleteScreenshot(tradeId, write.entityId)) {
                is Outcome.Ok -> { store.remove(write); store.screenshotGone(write.entityId) }
                is Outcome.Refused -> { store.remove(write); store.screenshotGone(write.entityId) }
                is Outcome.Retry -> { result = Drain.Retry; if (outcome.connection) return Drain.Retry }
                is Outcome.Conflict -> { store.remove(write); store.screenshotGone(write.entityId) }
                Outcome.SignedOut -> return Drain.SignedOut
            }
        }
        for (shot in store.screenshotsToSend()) {
            val trade = store.trade(shot.tradeId)
            if (trade == null) {
                store.screenshotGone(shot.id)
                continue
            }
            // The trade itself hasn't reached the server yet: its screenshots follow it.
            if (trade.localOnly) {
                result = Drain.Retry
                continue
            }
            when (val step = sendScreenshot(shot)) {
                null -> Unit
                Outcome.SignedOut -> return Drain.SignedOut
                is Outcome.Retry -> {
                    result = Drain.Retry
                    if (step.connection) return Drain.Retry
                }
                else -> Unit
            }
        }
        return result
    }

    /** One screenshot as far as it will go: null when it is done (or refused for good). */
    private suspend fun sendScreenshot(start: ScreenshotEntity): Outcome<Nothing>? {
        var shot = start
        if (shot.upload == UploadState.Local) {
            val file = shot.localPath?.let(::File)
            val type = ScreenshotUploadRequestDto.ContentType.entries.firstOrNull { it.value == shot.contentType }
            if (file == null || !file.exists() || type == null) {
                store.screenshotFailed(shot)
                return null
            }
            val request = ScreenshotUploadRequestDto(id = shot.id, contentType = type, bytes = shot.bytes, timeframeLabel = shot.timeframeLabel)
            val upload = when (val r = gateway.uploadUrl(shot.tradeId, request)) {
                is Outcome.Ok -> r.value
                else -> return stopped(shot, r)
            }
            when (val r = gateway.putBytes(upload.uploadUrl, file, shot.contentType)) {
                is Outcome.Ok -> Unit
                else -> return stopped(shot, r)
            }
            store.screenshotUploaded(shot)
            shot = shot.copy(upload = UploadState.Uploaded)
        }
        if (shot.upload == UploadState.Uploaded) {
            val confirmed = when (val r = gateway.confirmScreenshot(shot.tradeId, shot.id)) {
                is Outcome.Ok -> r.value
                else -> return stopped(shot, r)
            }
            store.screenshotReady(shot, confirmed)
            // A new screenshot goes last on the server; one moved or relabelled since is sent again.
            if (!shot.dirty && shot.position.toLong() == confirmed.position) return null
            shot = shot.copy(upload = UploadState.Ready, dirty = true)
        }
        if (shot.upload == UploadState.Ready && shot.dirty) {
            val updated = when (val r = gateway.updateScreenshot(shot.tradeId, shot.id, shot.timeframeLabel, shot.position.toLong())) {
                is Outcome.Ok -> r.value
                else -> return stopped(shot, r)
            }
            store.screenshotReady(shot.copy(dirty = false), updated)
        }
        return null
    }

    private suspend fun stopped(shot: ScreenshotEntity, outcome: Outcome<*>): Outcome<Nothing>? = when (outcome) {
        is Outcome.Retry -> outcome
        Outcome.SignedOut -> Outcome.SignedOut
        // Too many screenshots, over the quota, or not the image it said: it stays on the phone.
        is Outcome.Refused, is Outcome.Conflict -> { store.screenshotFailed(shot); null }
        is Outcome.Ok -> null
    }

    suspend fun sendReviews(): Drain {
        var result = Drain.Done
        while (true) {
            val write = next(WriteKind.ReviewPut) ?: break
            store.markSent(write)
            val body = JbJson.decodeFromString(PutDailyReviewDto.serializer(), write.payload)
            when (val outcome = gateway.putReview(write.entityId, body, write.baseVersion)) {
                is Outcome.Ok -> store.reviewConfirmed(write, outcome.value)
                // A review for the day was written elsewhere meanwhile: the server's copy wins.
                is Outcome.Conflict -> (outcome.current as? DailyReviewDto)?.let { store.reviewConfirmed(write, it) } ?: store.remove(write)
                is Outcome.Retry -> {
                    store.backToPending(write, outcome.reason)
                    result = Drain.Retry
                    if (outcome.connection) return Drain.Retry
                }
                is Outcome.Refused -> store.markFailed(write, outcome.code ?: "http ${outcome.status}")
                Outcome.SignedOut -> {
                    store.backToPending(write, "signed out")
                    return Drain.SignedOut
                }
            }
        }
        return result
    }

    /** All three steps in order. Screenshots of a trade still on its way wait for the next run. */
    suspend fun sendAll(): Drain {
        val steps = mutableListOf<Drain>()
        for (step in listOf(::sendTrades, ::sendScreenshots, ::sendReviews)) {
            val result = step()
            if (result == Drain.SignedOut) return result
            steps += result
        }
        return if (steps.all { it == Drain.Done }) Drain.Done else Drain.Retry
    }

    /**
     * PLAN.md §5's drift warning: the preview the phone showed against the server's final numbers. Only
     * logged; the server's copy replaces the phone's either way.
     */
    private suspend fun drift(write: OutboxEntity, server: TradeDto) {
        val local = store.trade(write.entityId)?.body ?: return
        val fields = listOf(
            "riskAmount" to (local.riskAmount to server.riskAmount),
            "plannedR" to (local.plannedR to server.plannedR),
            "realizedR" to (local.realizedR to server.realizedR),
            "netPnl" to (local.netPnl to server.netPnl),
        )
        for ((name, pair) in fields) {
            val (a, b) = pair
            if (a == null || b == null) continue
            if (a.toBigDecimal().compareTo(b.toBigDecimal()) != 0) log("Preview drift on ${write.entityId}: $name ${a} on the phone, $b on the server")
        }
    }
}
