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

    /** The UTC day the earliest open or not yet synced trade opened, if there is one. */
    suspend fun earliestRateDay(): LocalDate?

    suspend fun saveFxRates(rows: List<FxRateDto>)
}

/** How a sync ended. */
sealed interface SyncResult {
    data class Done(val received: Int) : SyncResult
    /** [retryAfterMillis]: the server answered 429 and asked for this wait before the next call. */
    data class Failed(val reason: String, val offline: Boolean, val retryAfterMillis: Long? = null) : SyncResult
    data object SignedOut : SyncResult
}

/**
 * GET /sync, page by page until `hasMore` is false (PLAN.md §9). Without a stored cursor it is a first
 * sync, which can be large; [onProgress] is told the running count after each page. A cursor the
 * server doesn't recognise (400 `bad_cursor`) starts a first sync again.
 *
 * Afterwards it refreshes the FX rates the offline previews choose from (§7): GET /fx-rates from
 * [RATE_LEAD_DAYS] days before the earliest open or not yet synced trade (or today) up to today, newest
 * first, in calls of at most [RATE_PAGE_DAYS] days, going back at most [RATE_MAX_DAYS].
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
                is Outcome.Retry -> return SyncResult.Failed(r.reason, offline = r.connection, retryAfterMillis = r.retryAfterMillis)
                is Outcome.Conflict -> return SyncResult.Failed("conflict", offline = false)
                Outcome.SignedOut -> return SyncResult.SignedOut
            }
        }
        refreshRates()
        return SyncResult.Done(received)
    }

    private suspend fun refreshRates() {
        val to = today()
        val earliest = store.earliestRateDay()?.takeIf { it.isBefore(to) } ?: to
        val from = maxOf(earliest.minusDays(RATE_LEAD_DAYS), to.minusDays(RATE_MAX_DAYS))
        var end = to
        while (!end.isBefore(from)) {
            val start = maxOf(from, end.minusDays(RATE_PAGE_DAYS - 1))
            when (val rates = gateway.fxRates(start.toString(), end.toString())) {
                is Outcome.Ok -> store.saveFxRates(rates.value)
                else -> return // The preview says when it has no rate; the next sync tries again.
            }
            end = start.minusDays(1)
        }
    }

    companion object {
        /** A day's rate is chosen from the rows up to 6 days before it (GET /fx-rates, calc/FxRates.kt). */
        const val RATE_LEAD_DAYS = 6L
        /** GET /fx-rates answers at most 31 days per call (`FX_RATES_MAX_DAYS` in the API). */
        const val RATE_PAGE_DAYS = 31L
        /** A trade open for longer than a year still gets its rates from the server's numbers, not these. */
        const val RATE_MAX_DAYS = 366L
    }
}
