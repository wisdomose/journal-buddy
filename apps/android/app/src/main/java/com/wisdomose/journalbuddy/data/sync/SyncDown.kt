package com.wisdomose.journalbuddy.data.sync

import com.wisdomose.journalbuddy.api.models.FxRateDto
import com.wisdomose.journalbuddy.api.models.SyncDto
import java.time.LocalDate
import java.time.ZoneOffset

/** What the sync needs from the phone's store; [RoomStore] on the phone, a fake in tests. */
interface SyncStore {
    suspend fun cursor(): String?
    suspend fun clearCursor()

    /**
     * Applies one page and stores its cursor, in one transaction: a page is either all in or not at
     * all, so a sync cut off halfway starts again from the last whole page.
     */
    suspend fun applyPage(page: SyncDto): PagePlan

    suspend fun saveFxRates(rows: List<FxRateDto>)
}

/** How a sync ended. */
sealed interface SyncResult {
    data class Done(val received: Int) : SyncResult
    data class Failed(val reason: String, val offline: Boolean) : SyncResult
    data object SignedOut : SyncResult
}

/**
 * GET /sync, page by page until `hasMore` is false (PLAN.md §9). Without a stored cursor it is a first
 * sync, which can be large; [onProgress] is told the running count after each page. A cursor the
 * server doesn't recognise (400 `bad_cursor`) starts a first sync again.
 *
 * Afterwards it refreshes the FX rates the offline Log trade preview chooses from (the last week of
 * GET /fx-rates rows, which covers today's trades; §7).
 */
class SyncDown(private val gateway: Gateway, private val store: SyncStore, private val today: () -> LocalDate = { LocalDate.now(ZoneOffset.UTC) }) {

    suspend fun run(onProgress: (received: Int, firstSync: Boolean) -> Unit = { _, _ -> }): SyncResult {
        var cursor = store.cursor()
        val firstSync = cursor == null
        var received = 0
        var restarted = false
        while (true) {
            when (val r = gateway.sync(cursor)) {
                is Outcome.Ok -> {
                    val plan = store.applyPage(r.value)
                    received += plan.size
                    onProgress(received, firstSync)
                    cursor = r.value.cursor
                    if (!r.value.hasMore) break
                }
                is Outcome.Refused -> {
                    if (r.code == "bad_cursor" && !restarted) {
                        restarted = true
                        store.clearCursor()
                        cursor = null
                        continue
                    }
                    return SyncResult.Failed(r.code ?: "http ${r.status}", offline = false)
                }
                is Outcome.Retry -> return SyncResult.Failed(r.reason, offline = r.connection)
                is Outcome.Conflict -> return SyncResult.Failed("conflict", offline = false)
                Outcome.SignedOut -> return SyncResult.SignedOut
            }
        }
        val to = today()
        when (val rates = gateway.fxRates(to.minusDays(6).toString(), to.toString())) {
            is Outcome.Ok -> store.saveFxRates(rates.value)
            else -> Unit // The preview says when it has no rate; the next sync tries again.
        }
        return SyncResult.Done(received)
    }
}
