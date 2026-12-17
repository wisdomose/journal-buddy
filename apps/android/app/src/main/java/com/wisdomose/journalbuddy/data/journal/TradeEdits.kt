package com.wisdomose.journalbuddy.data.journal

import com.wisdomose.journalbuddy.api.models.PutTradeDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.sync.Gateway
import com.wisdomose.journalbuddy.data.sync.Outcome

/** What [TradeEdits] needs from the phone's store; [com.wisdomose.journalbuddy.data.db.RoomStore] on the phone, a fake in tests. */
interface SyncedTradeStore {
    /** The server took the change: its copy replaces the phone's, and the trade's unsent writes, which the change carried, are dropped. */
    suspend fun tradeSaved(server: TradeDto)

    /** 409: the server's copy wins, the phone's change ([local], the PUT body) is kept as a conflict note. */
    suspend fun tradeSaveConflict(tradeId: String, local: String, server: TradeDto?)

    /** The trade is gone on the server: drop it and its writes. */
    suspend fun tradeGone(tradeId: String)
}

/** How an edit or delete of a synced trade ended. */
sealed interface TradeEdit {
    data class Ok(val trade: TradeDto?) : TradeEdit
    /** The server couldn't be reached. Nothing was changed or queued. */
    data object Offline : TradeEdit
    /** The trade had changed (or gone) on the server; the server's copy is on the phone now. */
    data object ChangedElsewhere : TradeEdit
    /** Refused, a server error or the session ended. Nothing was changed or queued. */
    data class Failed(val reason: String) : TradeEdit
}

/**
 * PLAN.md §9 "Online only": editing or deleting a trade the server already has calls the API at once
 * (PUT /trades/{id} or DELETE with If-Match), puts the answer into Room, then syncs down, as
 * [OnlineActions] does for accounts. Nothing goes through the outbox, so a change only shows as made
 * once the server has it. A 409 follows §9: the server's copy wins and the phone's change is kept as a
 * conflict note on the trade.
 */
class TradeEdits(private val gateway: Gateway, private val store: SyncedTradeStore, private val syncDown: suspend () -> Unit) {

    suspend fun put(trade: TradeEntity, body: PutTradeDto): TradeEdit =
        when (val r = gateway.putTrade(trade.id, body, trade.version)) {
            is Outcome.Ok -> {
                store.tradeSaved(r.value)
                syncDown()
                TradeEdit.Ok(r.value)
            }
            is Outcome.Conflict -> {
                store.tradeSaveConflict(trade.id, JbJson.encodeToString(PutTradeDto.serializer(), body), r.current as? TradeDto)
                TradeEdit.ChangedElsewhere
            }
            is Outcome.Refused -> if (r.status == 404) gone(trade.id) else TradeEdit.Failed(r.code ?: "http ${r.status}")
            else -> failed(r)
        }

    suspend fun delete(trade: TradeEntity): TradeEdit =
        when (val r = gateway.deleteTrade(trade.id, trade.version)) {
            is Outcome.Ok -> {
                store.tradeGone(trade.id)
                syncDown()
                TradeEdit.Ok(null)
            }
            // Already gone: what the user wanted.
            is Outcome.Refused -> if (r.status == 404) {
                store.tradeGone(trade.id)
                TradeEdit.Ok(null)
            } else TradeEdit.Failed(r.code ?: "http ${r.status}")
            is Outcome.Conflict -> {
                (r.current as? TradeDto)?.let { if (it.deletedAt == null) store.tradeSaved(it) else store.tradeGone(trade.id) }
                TradeEdit.ChangedElsewhere
            }
            else -> failed(r)
        }

    private suspend fun gone(id: String): TradeEdit {
        store.tradeGone(id)
        return TradeEdit.ChangedElsewhere
    }

    private fun failed(r: Outcome<*>): TradeEdit = when (r) {
        is Outcome.Retry -> if (r.connection) TradeEdit.Offline else TradeEdit.Failed(r.reason)
        Outcome.SignedOut -> TradeEdit.Failed("signed out")
        else -> TradeEdit.Failed(r.toString())
    }
}
