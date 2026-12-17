package com.wisdomose.journalbuddy.data.journal

import com.wisdomose.journalbuddy.data.db.ReviewEntity
import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.db.UploadState
import com.wisdomose.journalbuddy.data.db.toEntity
import com.wisdomose.journalbuddy.data.sync.localShot
import com.wisdomose.journalbuddy.data.sync.review
import com.wisdomose.journalbuddy.data.sync.trade
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wisdomose.journalbuddy.api.models.TradeDto

/** PLAN.md §9: what can be done without a connection. */
class OfflineRulesTest {
    private val synced = trade("t1").toEntity(SyncState.Synced, localOnly = false)
    private val madeOffline = trade("t2", version = 0).toEntity(SyncState.Pending, localOnly = true)
    private val closed = trade("t3").copy(status = TradeDto.Status.closed).toEntity(SyncState.Synced, localOnly = false)

    @Test
    fun `a synced trade is read-only offline and editable online`() {
        assertFalse(OfflineRules.canEdit(synced, online = false))
        assertFalse(OfflineRules.canDelete(synced, online = false))
        assertTrue(OfflineRules.canEdit(synced, online = true))
        assertTrue(OfflineRules.canDelete(synced, online = true))
    }

    @Test
    fun `a trade added offline stays editable until it syncs`() {
        assertTrue(OfflineRules.canEdit(madeOffline, online = false))
        assertTrue(OfflineRules.canDelete(madeOffline, online = false))
    }

    @Test
    fun `any open trade can be closed and given screenshots offline`() {
        assertTrue(OfflineRules.canClose(synced))
        assertFalse(OfflineRules.canClose(closed))
        assertTrue(OfflineRules.canAddScreenshots(synced))
    }

    @Test
    fun `offline, only screenshots that haven't synced can be relabelled or removed`() {
        val uploaded = localShot("s1", "t1", "/x").copy(upload = UploadState.Ready)
        val pending = localShot("s2", "t1", "/x")
        assertFalse(OfflineRules.canEditScreenshot(synced, uploaded, online = false))
        assertTrue(OfflineRules.canEditScreenshot(synced, pending, online = false))
        assertTrue(OfflineRules.canEditScreenshot(madeOffline, uploaded, online = false))
        assertTrue(OfflineRules.canEditScreenshot(synced, uploaded, online = true))
    }

    @Test
    fun `offline, screenshots are reordered only on a trade made offline`() {
        assertFalse(OfflineRules.canReorderScreenshots(synced, online = false))
        assertTrue(OfflineRules.canReorderScreenshots(madeOffline, online = false))
        assertTrue(OfflineRules.canReorderScreenshots(synced, online = true))
    }

    @Test
    fun `offline, a review can be written only for a day without one`() {
        val syncedReview = ReviewEntity("2026-12-15", review("2026-12-15"), SyncState.Synced, localOnly = false)
        val offlineReview = ReviewEntity("2026-12-15", review("2026-12-15"), SyncState.Pending, localOnly = true)
        assertTrue(OfflineRules.canWriteReview(null, online = false))
        assertFalse(OfflineRules.canWriteReview(syncedReview, online = false))
        assertTrue(OfflineRules.canWriteReview(offlineReview, online = false))
        assertTrue(OfflineRules.canWriteReview(syncedReview, online = true))
    }

    @Test
    fun `accounts and settings change only online`() {
        assertFalse(OfflineRules.canChangeSettings(online = false))
        assertTrue(OfflineRules.canChangeSettings(online = true))
    }
}
