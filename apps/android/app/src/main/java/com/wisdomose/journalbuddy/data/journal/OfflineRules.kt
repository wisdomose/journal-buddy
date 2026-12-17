package com.wisdomose.journalbuddy.data.journal

import com.wisdomose.journalbuddy.data.db.ReviewEntity
import com.wisdomose.journalbuddy.data.db.ScreenshotEntity
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.db.UploadState

/**
 * What can be done offline (PLAN.md §9, agreed with the owner): read everything; add a trade, close an
 * open trade, add screenshots, write a review for a day without one; edit only what was added offline
 * and has not synced yet. Online, everything goes through the outbox all the same.
 */
object OfflineRules {
    /** Change a trade's fields, its setup, its rules checklist; reorder, relabel or remove its screenshots. */
    fun canEdit(trade: TradeEntity, online: Boolean) = online || trade.localOnly

    /** Add an exit that closes it: allowed offline for any open trade, synced or not. */
    fun canClose(trade: TradeEntity) = trade.status == "open"

    /** Relabel or remove a screenshot: any of an unsynced trade, or one added offline that hasn't uploaded yet. */
    fun canEditScreenshot(trade: TradeEntity, shot: ScreenshotEntity, online: Boolean) =
        canEdit(trade, online) || shot.upload != UploadState.Ready

    /** Reorder screenshots: moving one shifts the others, so only on a trade that can be edited. */
    fun canReorderScreenshots(trade: TradeEntity, online: Boolean) = canEdit(trade, online)

    fun canAddScreenshots(@Suppress("UNUSED_PARAMETER") trade: TradeEntity) = true

    fun canDelete(trade: TradeEntity, online: Boolean) = online || trade.localOnly

    /** A review for a day that has none, or one written offline that hasn't synced. */
    fun canWriteReview(existing: ReviewEntity?, online: Boolean) = online || existing == null || existing.localOnly

    /** Accounts, deposits, settings: synced data with nothing offline-made about it, so online only. */
    fun canChangeSettings(online: Boolean) = online
}
