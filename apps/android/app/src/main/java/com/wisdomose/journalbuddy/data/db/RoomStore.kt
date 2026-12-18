package com.wisdomose.journalbuddy.data.db

import androidx.room.withTransaction
import com.wisdomose.journalbuddy.api.models.DailyReviewDto
import com.wisdomose.journalbuddy.api.models.FxRateDto
import com.wisdomose.journalbuddy.api.models.ScreenshotDto
import com.wisdomose.journalbuddy.api.models.SyncDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.data.journal.SyncedTradeStore
import com.wisdomose.journalbuddy.data.sync.OutboxStore
import com.wisdomose.journalbuddy.data.sync.PagePlan
import com.wisdomose.journalbuddy.data.sync.SyncPage
import com.wisdomose.journalbuddy.data.sync.SyncStore
import java.io.File
import java.time.Instant

/** Keys in the `meta` table. */
object Meta {
    const val CURSOR = "sync.cursor"
    const val LAST_SYNC = "sync.last"
    const val USER_ID = "user.id"
    const val ME = "user.me"
    const val DASHBOARD = "cache.dashboard"
    const val FOLDER = "cache.folder"
    const val CALENDAR = "cache.calendar"
    const val ANALYTICS = "cache.analytics"
    const val COMPARE = "cache.compare"
    const val SEARCH = "cache.search"
    const val REPORTS = "cache.reports"
    /** The account the screens show; none for all of them. */
    const val SELECTED_ACCOUNT = "ui.account"
}

fun TradeDto.toEntity(sync: SyncState, localOnly: Boolean) = TradeEntity(
    id = id,
    accountId = accountId,
    instrumentId = instrumentId,
    setupId = setupId,
    variantId = variantId,
    openedAtMillis = Instant.parse(openedAt).toEpochMilli(),
    tradingDay = tradingDay,
    status = status.value,
    result = result?.value,
    session = session?.value,
    ruleBroken = ruleBreaks.isNotEmpty(),
    version = version,
    body = this,
    sync = sync,
    localOnly = localOnly,
)

/** The Room side of the sync and the outbox: every multi-row change runs in one transaction. */
class RoomStore(private val db: JournalDatabase) : SyncStore, OutboxStore, SyncedTradeStore {
    private val dao = db.dao()

    // ---- Sync ----

    override suspend fun cursor(): String? = dao.meta(Meta.CURSOR)
    override suspend fun clearCursor() = dao.deleteMeta(Meta.CURSOR)

    override suspend fun applyPage(page: SyncDto): PagePlan = db.withTransaction {
        val waiting = dao.outboxNow()
        val pendingTrades = waiting.filter { it.kind == WriteKind.TradePut || it.kind == WriteKind.TradeDelete }.map { it.entityId }.toSet()
        val pendingReviews = waiting.filter { it.kind == WriteKind.ReviewPut }.map { it.entityId }.toSet()
        val plan = SyncPage.plan(page, pendingTrades, pendingReviews)

        if (plan.deleteTrades.isNotEmpty()) dropTrades(plan.deleteTrades)
        for (trade in plan.trades) storeServerTrade(trade)
        dao.upsertAccounts(plan.accounts.map { AccountEntity(it.id, it.name, it.archived, it.createdAt, it) })
        if (plan.deleteAccounts.isNotEmpty()) dao.deleteAccounts(plan.deleteAccounts)
        dao.upsertTransactions(plan.transactions.map { TransactionEntity(it.id, it.accountId, it.at, it) })
        if (plan.deleteTransactions.isNotEmpty()) dao.deleteTransactions(plan.deleteTransactions)
        dao.upsertSetups(plan.setups.map { SetupEntity(it.id, it.name, it.archived, it) })
        if (plan.deleteSetups.isNotEmpty()) dao.deleteSetups(plan.deleteSetups)
        dao.upsertTags(plan.tags.map { TagEntity(it.id, it.kind.value, it.position, it) })
        if (plan.deleteTags.isNotEmpty()) dao.deleteTags(plan.deleteTags)
        dao.upsertFolders(plan.folders.map { FolderEntity(it.id, it.position, it) })
        if (plan.deleteFolders.isNotEmpty()) dao.deleteFolders(plan.deleteFolders)
        dao.upsertInstruments(plan.instruments.map { InstrumentEntity(it.id, it.symbol, it) })
        if (plan.deleteInstruments.isNotEmpty()) dao.deleteInstruments(plan.deleteInstruments)
        plan.settings?.let { dao.upsertSettings(SettingsEntity(body = it)) }
        dao.upsertReviews(plan.reviews.map { ReviewEntity(it.date, it, SyncState.Synced, localOnly = false) })
        dao.putMeta(MetaEntity(Meta.CURSOR, plan.cursor))
        dao.putMeta(MetaEntity(Meta.LAST_SYNC, Instant.now().toString()))
        plan
    }

    override suspend fun earliestRateDay(): java.time.LocalDate? =
        dao.earliestOpenOrUnsyncedMillis()?.let { Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate() }

    override suspend fun saveFxRates(rows: List<FxRateDto>) =
        dao.upsertFxRates(rows.map { FxRateEntity(it.date, it.base, it.quote, it.rate) })

    /**
     * The server's copy of a trade, with its screenshots: the server's list wins, except screenshots
     * this phone is still sending, and a file this phone picked is kept so it shows offline.
     */
    private suspend fun storeServerTrade(trade: TradeDto) {
        // An answer older than the copy already here (a write that was on its way while the trade was
        // edited directly) doesn't replace it.
        val here = dao.tradeNow(trade.id)
        if (here != null && here.sync == SyncState.Synced && here.version > trade.version) return
        dao.upsertTrades(listOf(trade.toEntity(SyncState.Synced, localOnly = false)))
        val local = dao.screenshotsNow(trade.id).associateBy { it.id }
        val server = trade.screenshots.filter { it.status == ScreenshotDto.Status.ready }
        val serverIds = server.map { it.id }.toSet()
        val stale = local.values.filter { it.id !in serverIds && it.upload == UploadState.Ready && !it.removed }
        if (stale.isNotEmpty()) {
            stale.forEach { it.localPath?.let { path -> File(path).delete() } }
            dao.deleteScreenshots(stale.map { it.id })
        }
        dao.upsertScreenshots(server.map { s -> local[s.id].mergedWith(s) })
    }

    private fun ScreenshotEntity?.mergedWith(s: ScreenshotDto) = ScreenshotEntity(
        id = s.id,
        tradeId = s.tradeId,
        position = s.position.toInt(),
        timeframeLabel = if (this?.dirty == true) timeframeLabel else s.timeframeLabel,
        contentType = s.contentType,
        bytes = s.bytes,
        width = s.width,
        height = s.height,
        localPath = this?.localPath,
        remoteUrl = s.url,
        upload = UploadState.Ready,
        version = s.version,
        removed = this?.removed ?: false,
        dirty = this?.dirty ?: false,
    )

    private suspend fun dropTrades(ids: List<String>) {
        for (shot in ids.flatMap { dao.screenshotsNow(it) }) shot.localPath?.let { File(it).delete() }
        dao.deleteScreenshotsOf(ids)
        dao.deleteWritesFor(ids)
        dao.deleteTrades(ids)
    }

    // ---- Outbox ----

    override suspend fun writes(): List<OutboxEntity> = dao.outboxNow()

    // Each changes only the row's state, by its seq: the copy the outbox holds may be older than the row
    // (a newer change merged into it), and a row removed meanwhile (a conflict, a delete) stays removed.
    // An attempt is counted once, when it is sent.

    override suspend fun claim(write: OutboxEntity): OutboxEntity? = db.withTransaction {
        if (dao.claimWrite(write.seq) == 0) null else dao.writeNow(write.seq)
    }

    override suspend fun backToPending(write: OutboxEntity, error: String) {
        dao.writeBackToPending(write.seq, error)
    }

    override suspend fun markFailed(write: OutboxEntity, error: String) = db.withTransaction {
        if (dao.markWriteFailed(write.seq, error) > 0) {
            // Later unsent writes of the same item fold into the failed one: the newest change is what a
            // retry sends.
            val later = dao.writesFor(write.entityId).filter { it.seq > write.seq && it.kind == write.kind && it.state == WriteState.Pending }
            later.maxByOrNull { it.seq }?.let { newest -> dao.writeNow(write.seq)?.let { dao.upsertWrite(it.copy(payload = newest.payload)) } }
            later.forEach { dao.deleteWrite(it) }
            when (write.kind) {
                WriteKind.TradePut, WriteKind.TradeDelete -> dao.tradeNow(write.entityId)?.let { dao.upsertTrades(listOf(it.copy(sync = SyncState.Failed))) }
                WriteKind.ReviewPut -> dao.reviewNow(write.entityId)?.let { dao.upsertReviews(listOf(it.copy(sync = SyncState.Failed))) }
                WriteKind.ScreenshotRemove -> Unit
            }
        }
        Unit
    }

    override suspend fun remove(write: OutboxEntity) = dao.deleteWrite(write)

    override suspend fun failedWrites(): List<OutboxEntity> = dao.failedWrites()

    override suspend fun review(date: String): ReviewEntity? = dao.reviewNow(date)

    override suspend fun reviewConflict(write: OutboxEntity, server: DailyReviewDto) = db.withTransaction {
        val writes = dao.writesFor(write.entityId).filter { it.kind == WriteKind.ReviewPut }
        val newest = (writes + write).maxBy { it.seq }
        dao.upsertReviewNote(ReviewNoteEntity(date = write.entityId, createdAtMillis = System.currentTimeMillis(), local = newest.payload))
        writes.forEach { dao.deleteWrite(it) }
        dao.deleteWrite(write)
        dao.upsertReviews(listOf(ReviewEntity(server.date, server, SyncState.Synced, localOnly = false)))
    }

    override suspend fun tradeConfirmed(write: OutboxEntity, server: TradeDto) = db.withTransaction {
        dao.deleteWrite(write)
        val waiting = dao.writesFor(write.entityId).filter { it.kind == WriteKind.TradePut || it.kind == WriteKind.TradeDelete }
        if (waiting.isEmpty()) {
            storeServerTrade(server)
        } else {
            // A newer change made while this one was on its way: it now goes up against the server's
            // new version, and the phone keeps showing it until then.
            waiting.forEach { dao.upsertWrite(it.copy(baseVersion = server.version)) }
            dao.tradeNow(write.entityId)?.let { dao.upsertTrades(listOf(it.copy(version = server.version, localOnly = false))) }
        }
        Unit
    }

    override suspend fun tradeConflict(write: OutboxEntity, server: TradeDto?) = db.withTransaction {
        val writes = dao.writesFor(write.entityId).filter { it.kind == WriteKind.TradePut || it.kind == WriteKind.TradeDelete }
        val newest = (writes + write).filter { it.kind == WriteKind.TradePut }.maxByOrNull { it.seq }
        if (newest != null) dao.upsertConflictNote(ConflictNoteEntity(tradeId = write.entityId, createdAtMillis = System.currentTimeMillis(), local = newest.payload))
        writes.forEach { dao.deleteWrite(it) }
        dao.deleteWrite(write)
        if (server != null && server.deletedAt == null) storeServerTrade(server) else dropTrades(listOf(write.entityId))
    }

    override suspend fun tradeGone(tradeId: String) = db.withTransaction {
        dropTrades(listOf(tradeId))
    }

    override suspend fun trade(id: String): TradeEntity? = dao.tradeNow(id)

    // ---- Synced trades edited directly (TradeEdits) ----

    override suspend fun tradeSaved(server: TradeDto) = db.withTransaction {
        dao.deleteUnsentWritesFor(listOf(server.id))
        storeServerTrade(server)
    }

    override suspend fun tradeSaveConflict(tradeId: String, local: String, server: TradeDto?) = db.withTransaction {
        dao.upsertConflictNote(ConflictNoteEntity(tradeId = tradeId, createdAtMillis = System.currentTimeMillis(), local = local))
        if (server == null) return@withTransaction
        dao.deleteUnsentWritesFor(listOf(tradeId))
        if (server.deletedAt == null) storeServerTrade(server) else dropTrades(listOf(tradeId))
    }

    override suspend fun screenshotsToSend(): List<ScreenshotEntity> = dao.screenshotsToSend()

    override suspend fun screenshotUploaded(shot: ScreenshotEntity) = updateShot(shot.id) { it.copy(upload = UploadState.Uploaded) }

    override suspend fun screenshotReady(shot: ScreenshotEntity, server: ScreenshotDto) = updateShot(shot.id) {
        it.copy(upload = UploadState.Ready, remoteUrl = server.url, version = server.version, width = server.width, height = server.height, dirty = shot.dirty && it.dirty)
    }

    override suspend fun screenshotFailed(shot: ScreenshotEntity) = updateShot(shot.id) { it.copy(upload = UploadState.Failed) }

    override suspend fun screenshotGone(id: String) = db.withTransaction {
        dao.screenshotNow(id)?.localPath?.let { File(it).delete() }
        dao.deleteScreenshots(listOf(id))
    }

    private suspend fun updateShot(id: String, change: (ScreenshotEntity) -> ScreenshotEntity) = db.withTransaction {
        dao.screenshotNow(id)?.let { dao.upsertScreenshots(listOf(change(it))) }
        Unit
    }

    override suspend fun reviewConfirmed(write: OutboxEntity, server: DailyReviewDto) = db.withTransaction {
        dao.deleteWrite(write)
        val waiting = dao.writesFor(write.entityId).filter { it.kind == WriteKind.ReviewPut }
        if (waiting.isEmpty()) {
            dao.upsertReviews(listOf(ReviewEntity(server.date, server, SyncState.Synced, localOnly = false)))
        } else {
            // A newer change saved while this one was on its way: it goes up against the server's version.
            waiting.forEach { dao.upsertWrite(it.copy(baseVersion = server.version)) }
            dao.reviewNow(write.entityId)?.let { dao.upsertReviews(listOf(it.copy(localOnly = false, body = it.body.copy(version = server.version)))) }
        }
        Unit
    }
}
