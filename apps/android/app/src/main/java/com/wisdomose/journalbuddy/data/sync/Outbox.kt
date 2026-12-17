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
import com.wisdomose.journalbuddy.data.db.ReviewEntity
import com.wisdomose.journalbuddy.data.db.ScreenshotEntity
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.db.UploadState
import com.wisdomose.journalbuddy.data.db.WriteKind
import java.io.File

/** What the outbox needs from the phone's store; [com.wisdomose.journalbuddy.data.db.RoomStore] on the phone, a fake in tests. */
interface OutboxStore {
    /** Writes not yet confirmed and not failed, oldest first. A write left `Sent` by a killed run is sent again. */
    suspend fun writes(): List<OutboxEntity>
    /**
     * Claims [write] for sending, atomically: it becomes `Sent` (one attempt counted) only if it is still
     * pending, or `Sent` by a run that was killed. Returns the row as claimed, which is what gets sent: a
     * newer change merged into it after [write] was read goes with it, and a change saved from now on
     * becomes a new pending write. Null when the write is gone (confirmed, dropped, deleted) or failed.
     * The others change only the row's state and error.
     */
    suspend fun claim(write: OutboxEntity): OutboxEntity?
    suspend fun backToPending(write: OutboxEntity, error: String)

    /**
     * The server refused [write] for good: it is kept as failed and its item shows as failed. Writes of the
     * same item queued after it are folded into it (the newest change wins), so they don't go up against
     * what was refused; retrying or editing the item sends the failed write again.
     */
    suspend fun markFailed(write: OutboxEntity, error: String)

    /** Failed writes, oldest first. */
    suspend fun failedWrites(): List<OutboxEntity>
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

    /** As [tradeConflict], for a day's review: the server's review wins, the phone's becomes a review note. */
    suspend fun reviewConflict(write: OutboxEntity, server: DailyReviewDto)

    suspend fun review(date: String): ReviewEntity?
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

    /**
     * Items whose write was put back for a retry in this run. Their later writes wait for the next run:
     * sent now, they would go without the version the first one gets back (If-Match from before it, or
     * none for a new trade) and come back as a false conflict.
     */
    private val held = mutableSetOf<Pair<WriteKind, String>>()

    private fun itemOf(write: OutboxEntity) = (if (write.kind == WriteKind.TradeDelete) WriteKind.TradePut else write.kind) to write.entityId

    /**
     * Why the run stopped early: no connection, or a 429. Nothing else would get through, so the steps
     * after it are not tried either. Null while the run goes on.
     */
    var halt: Outcome.Retry? = null
        private set

    /** The wait a 429 asked for, if the run stopped on one. */
    val retryAfterMillis: Long? get() = halt?.retryAfterMillis

    private fun halted(outcome: Outcome.Retry): Drain {
        halt = outcome
        return Drain.Retry
    }

    /** The next write of [kinds] to send in this run, claimed; null when there is none. */
    private suspend fun next(vararg kinds: WriteKind): OutboxEntity? {
        while (true) {
            val write = store.writes().firstOrNull { it.kind in kinds && itemOf(it) !in held && tried.add(it.seq) } ?: return null
            store.claim(write)?.let { return it }
        }
    }

    private suspend fun putBack(write: OutboxEntity, outcome: Outcome.Retry) {
        store.backToPending(write, outcome.reason)
        held += itemOf(write)
    }

    suspend fun sendTrades(): Drain {
        var result = Drain.Done
        while (true) {
            val write = next(WriteKind.TradePut, WriteKind.TradeDelete) ?: break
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
                // Without the server's copy in the answer, it is fetched below, as for a refusal.
                is Outcome.Conflict -> (outcome.current as? TradeDto)?.let { store.tradeConflict(write, it) } ?: refused(write, "version_conflict")
                is Outcome.Retry -> {
                    putBack(write, outcome)
                    result = Drain.Retry
                    if (outcome.stopsRun) return halted(outcome)
                }
                is Outcome.Refused -> when {
                    // Deleting what is already gone, or a trade that isn't the user's: nothing to keep.
                    write.kind == WriteKind.TradeDelete && outcome.status == 404 -> store.tradeGone(write.entityId)
                    // Deleted on the phone meanwhile (a trade made here, deleted while its create was on its way).
                    store.trade(write.entityId) == null -> store.tradeGone(write.entityId)
                    else -> refused(write, outcome.code ?: "http ${outcome.status}")
                }
                Outcome.SignedOut -> {
                    store.backToPending(write, "signed out")
                    return Drain.SignedOut
                }
            }
        }
        return worst(result, resolveFailed(WriteKind.TradePut, WriteKind.TradeDelete))
    }

    private suspend fun refused(write: OutboxEntity, error: String) {
        store.markFailed(write, error)
        held += itemOf(write)
    }

    private fun worst(a: Drain, b: Drain): Drain = when {
        a == Drain.SignedOut || b == Drain.SignedOut -> Drain.SignedOut
        a == Drain.Retry || b == Drain.Retry -> Drain.Retry
        else -> Drain.Done
    }

    /**
     * Failed writes of items the server has (PLAN.md §9, issue #6): the server's copy is fetched and wins,
     * and the phone's change is kept as a note. A sync page skipped the item while the write was waiting,
     * so this is also how the phone gets the server's newer version. A failed write of an item made on
     * the phone stays: the item shows as failed, with Retry and Discard.
     */
    private suspend fun resolveFailed(vararg kinds: WriteKind): Drain {
        var result = Drain.Done
        for (write in store.failedWrites().filter { it.kind in kinds }) {
            val outcome: Outcome<Any> = when (write.kind) {
                WriteKind.TradePut, WriteKind.TradeDelete -> {
                    val trade = store.trade(write.entityId)
                    if (trade == null) { store.tradeGone(write.entityId); continue }
                    if (trade.localOnly) continue
                    gateway.getTrade(write.entityId)
                }
                WriteKind.ReviewPut -> {
                    val review = store.review(write.entityId)
                    if (review == null || review.localOnly) continue
                    gateway.getReview(write.entityId)
                }
                WriteKind.ScreenshotRemove -> continue
            }
            when (outcome) {
                is Outcome.Ok -> when (val value = outcome.value) {
                    is TradeDto -> store.tradeConflict(write, value)
                    is DailyReviewDto -> store.reviewConflict(write, value)
                }
                is Outcome.Refused -> if (outcome.status == 404 && write.kind != WriteKind.ReviewPut) store.tradeGone(write.entityId)
                is Outcome.Retry -> {
                    result = Drain.Retry
                    if (outcome.stopsRun) { halt = outcome; return Drain.Retry }
                }
                Outcome.SignedOut -> return Drain.SignedOut
                is Outcome.Conflict -> Unit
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
                is Outcome.Retry -> { result = Drain.Retry; if (outcome.stopsRun) return halted(outcome) }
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
            // The trade itself hasn't reached the server yet: its screenshots follow it. They wait without
            // asking for a retry: the trade's own write does that while it is pending, and a trade the
            // server refused must not keep the rest of the outbox retrying.
            if (trade.localOnly) continue
            when (val step = sendScreenshot(shot)) {
                null -> Unit
                Outcome.SignedOut -> return Drain.SignedOut
                is Outcome.Retry -> {
                    result = Drain.Retry
                    if (step.stopsRun) return halted(step)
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
            // A presigned URL answered 403 (expired, or the storage refused it): one fresh URL, then failed.
            var urls = 0
            while (true) {
                val upload = when (val r = gateway.uploadUrl(shot.tradeId, request)) {
                    is Outcome.Ok -> r.value
                    else -> return stopped(shot, r)
                }
                urls++
                when (val r = gateway.putBytes(upload.uploadUrl, file, shot.contentType)) {
                    is Outcome.Ok -> break
                    is Outcome.Refused -> if (r.status == 403 && urls < PRESIGNED_URL_TRIES) continue else return stopped(shot, r)
                    else -> return stopped(shot, r)
                }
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
            val body = JbJson.decodeFromString(PutDailyReviewDto.serializer(), write.payload)
            when (val outcome = gateway.putReview(write.entityId, body, write.baseVersion)) {
                is Outcome.Ok -> store.reviewConfirmed(write, outcome.value)
                // A review for the day was written elsewhere meanwhile: the server's copy wins, the phone's is
                // kept as a note. Without the server's copy in the answer, it is fetched below.
                is Outcome.Conflict -> (outcome.current as? DailyReviewDto)?.let { store.reviewConflict(write, it) } ?: refused(write, "version_conflict")
                is Outcome.Retry -> {
                    putBack(write, outcome)
                    result = Drain.Retry
                    if (outcome.stopsRun) return halted(outcome)
                }
                is Outcome.Refused -> refused(write, outcome.code ?: "http ${outcome.status}")
                Outcome.SignedOut -> {
                    store.backToPending(write, "signed out")
                    return Drain.SignedOut
                }
            }
        }
        return worst(result, resolveFailed(WriteKind.ReviewPut))
    }

    /**
     * All three steps in order. A Retry in one step doesn't stop the next (PLAN.md §9: no single item
     * holds up the others); only a [halt] or a 401 does. Screenshots of a trade still on its way wait
     * for the next run.
     */
    suspend fun sendAll(): Drain {
        var result = Drain.Done
        for (step in listOf(::sendTrades, ::sendScreenshots, ::sendReviews)) {
            when (step()) {
                Drain.SignedOut -> return Drain.SignedOut
                Drain.Retry -> result = Drain.Retry
                Drain.Done -> Unit
            }
            if (halt != null) return Drain.Retry
        }
        return result
    }

    /**
     * PLAN.md §5's drift warning: the preview the phone showed against the server's final numbers. Only
     * logged; the server's copy replaces the phone's either way.
     */
    companion object {
        /** Presigned upload URLs tried per screenshot per run: the first, and one fresh one after a 403. */
        const val PRESIGNED_URL_TRIES = 2
    }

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
