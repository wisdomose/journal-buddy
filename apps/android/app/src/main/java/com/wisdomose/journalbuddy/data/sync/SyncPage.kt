package com.wisdomose.journalbuddy.data.sync

import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.DailyReviewDto
import com.wisdomose.journalbuddy.api.models.FolderDto
import com.wisdomose.journalbuddy.api.models.InstrumentDto
import com.wisdomose.journalbuddy.api.models.SettingsDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.SyncDeletedDto
import com.wisdomose.journalbuddy.api.models.SyncDto
import com.wisdomose.journalbuddy.api.models.TagDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.TransactionDto

/**
 * What one page of GET /sync does to the phone's copy, worked out without touching the database so it
 * can be tested on its own ([SyncPageTest]); [RoomSyncStore] then writes it in one transaction with
 * the page's cursor.
 *
 * - Everything sent replaces the phone's row: the server's copy is final.
 * - Except a trade or review with a change still waiting in the outbox: that change was made against an
 *   older version and goes up with it as If-Match, so the server decides (a conflict keeps the server's
 *   copy and a note, §9). Overwriting it here would lose the change before the server ever saw it.
 * - A trade the server sends with `deletedAt` set is gone (a soft delete), the same as a tombstone.
 * - Tombstones delete, pending or not: there is nothing left on the server for a change to apply to.
 */
data class PagePlan(
    val cursor: String,
    val trades: List<TradeDto> = emptyList(),
    val deleteTrades: List<String> = emptyList(),
    val accounts: List<AccountDto> = emptyList(),
    val deleteAccounts: List<String> = emptyList(),
    val transactions: List<TransactionDto> = emptyList(),
    val deleteTransactions: List<String> = emptyList(),
    val setups: List<SetupDto> = emptyList(),
    val deleteSetups: List<String> = emptyList(),
    val tags: List<TagDto> = emptyList(),
    val deleteTags: List<String> = emptyList(),
    val folders: List<FolderDto> = emptyList(),
    val deleteFolders: List<String> = emptyList(),
    val instruments: List<InstrumentDto> = emptyList(),
    val deleteInstruments: List<String> = emptyList(),
    val settings: SettingsDto? = null,
    val reviews: List<DailyReviewDto> = emptyList(),
) {
    /** Rows this page wrote or removed, for the first sync's progress. */
    val size: Int
        get() = trades.size + deleteTrades.size + accounts.size + deleteAccounts.size + transactions.size +
            deleteTransactions.size + setups.size + deleteSetups.size + tags.size + deleteTags.size + folders.size +
            deleteFolders.size + instruments.size + deleteInstruments.size + reviews.size + (if (settings != null) 1 else 0)
}

object SyncPage {
    fun plan(page: SyncDto, pendingTrades: Set<String>, pendingReviews: Set<String>): PagePlan {
        val deleted = page.deleted.groupBy({ it.type }, { it.id })
        fun gone(type: SyncDeletedDto.Type) = deleted[type].orEmpty()

        val softDeleted = page.trades.filter { it.deletedAt != null }.map { it.id }
        val tradeTombstones = (gone(SyncDeletedDto.Type.trade) + softDeleted).distinct()
        val tombstoned = tradeTombstones.toSet()

        return PagePlan(
            cursor = page.cursor,
            trades = page.trades.filter { it.id !in tombstoned && it.id !in pendingTrades },
            deleteTrades = tradeTombstones,
            accounts = page.accounts,
            deleteAccounts = gone(SyncDeletedDto.Type.account),
            transactions = page.transactions,
            deleteTransactions = gone(SyncDeletedDto.Type.transaction),
            setups = page.setups,
            deleteSetups = gone(SyncDeletedDto.Type.setup),
            tags = page.tags,
            deleteTags = gone(SyncDeletedDto.Type.tag),
            folders = page.folders,
            deleteFolders = gone(SyncDeletedDto.Type.folder),
            instruments = page.instruments,
            deleteInstruments = gone(SyncDeletedDto.Type.instrument),
            settings = page.settings,
            reviews = page.reviews.filter { it.exists && it.date !in pendingReviews },
        )
    }
}
