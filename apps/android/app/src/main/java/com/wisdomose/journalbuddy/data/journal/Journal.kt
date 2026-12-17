package com.wisdomose.journalbuddy.data.journal

import androidx.room.withTransaction
import com.wisdomose.journalbuddy.api.models.DailyReviewDto
import com.wisdomose.journalbuddy.api.models.PutDailyReviewDto
import com.wisdomose.journalbuddy.api.models.PutTradeDto
import com.wisdomose.journalbuddy.api.models.ReviewDayDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.calc.FxRates
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.db.ConflictNoteEntity
import com.wisdomose.journalbuddy.data.db.JournalDatabase
import com.wisdomose.journalbuddy.data.db.OutboxEntity
import com.wisdomose.journalbuddy.data.db.ReviewEntity
import com.wisdomose.journalbuddy.data.db.ReviewNoteEntity
import com.wisdomose.journalbuddy.data.db.ScreenshotEntity
import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.db.UploadState
import com.wisdomose.journalbuddy.data.db.WriteKind
import com.wisdomose.journalbuddy.data.db.WriteState
import com.wisdomose.journalbuddy.data.db.toEntity
import kotlinx.coroutines.flow.first
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** Why a change couldn't be saved. The last three come from the server, for a synced trade ([TradeEdits]). */
class SaveRefused(val reason: Reason) : Exception(reason.name) {
    enum class Reason { NoAccount, NoInstrument, ReadOnlyOffline, Offline, ChangedElsewhere, Failed }
}

/**
 * Where a change to a trade goes (PLAN.md §9). A trade made on the phone that the server hasn't had
 * yet, and closing any trade, go through the outbox (both are allowed offline). Editing or deleting a
 * trade the server has calls the API directly, and only online.
 */
object TradeRoute {
    enum class Way { Outbox, Api, ReadOnlyOffline }

    fun save(existing: TradeEntity?, online: Boolean, closingOnly: Boolean): Way = when {
        existing == null || existing.localOnly || closingOnly -> Way.Outbox
        !online -> Way.ReadOnlyOffline
        else -> Way.Api
    }

    fun delete(trade: TradeEntity, online: Boolean): Way = when {
        trade.localOnly -> Way.Outbox
        !online -> Way.ReadOnlyOffline
        else -> Way.Api
    }
}

/**
 * Coalescing (PLAN.md §9's queue): a newer change to an item replaces its write that hasn't left yet,
 * or the one the server refused (the change is then its retry), keeping its place, the version it was
 * made against and nothing else. A write already on its way is left alone and the new one queues behind it.
 */
object Coalesce {
    fun next(unsent: OutboxEntity?, kind: WriteKind, entityId: String, payload: String, baseVersion: Long?, now: Long): OutboxEntity =
        unsent?.copy(payload = payload, state = WriteState.Pending, lastError = null)
            ?: OutboxEntity(kind = kind, entityId = entityId, payload = payload, baseVersion = baseVersion, createdAtMillis = now)
}

/**
 * What deleting a trade does to the outbox. Writes not yet on their way are dropped; one already sent
 * is left alone, since the server may be applying it now. The server is told unless it never heard of
 * the trade: a trade made on the phone whose create is still on its way gets its delete queued behind
 * the create (without If-Match: the create's answer gives it the version, as for any later write).
 */
object TradeDeletion {
    data class Plan(val drop: List<OutboxEntity>, val queue: OutboxEntity?)

    fun plan(trade: TradeEntity, writes: List<OutboxEntity>, now: Long): Plan {
        val inFlight = writes.any { it.state == WriteState.Sent }
        val queue = if (trade.localOnly && !inFlight) null else OutboxEntity(
            kind = WriteKind.TradeDelete, entityId = trade.id, payload = "",
            baseVersion = if (trade.localOnly) null else trade.version, createdAtMillis = now,
        )
        return Plan(drop = writes.filter { it.state != WriteState.Sent }, queue = queue)
    }
}

/**
 * Every change the app makes to the journal. Each goes into Room first, marked pending, with its write in
 * the outbox, in one transaction; then [kick] asks WorkManager to send the outbox (PLAN.md §9).
 */
class Journal(
    private val db: JournalDatabase,
    private val kick: () -> Unit,
    /** Edits and deletes of synced trades, straight to the API. */
    private val edits: TradeEdits,
    private val now: () -> Instant = { Instant.now() },
) {
    private val dao = db.dao()

    /** The replay key of a write: milliseconds, as the server compares them. */
    fun stamp(): String = now().truncatedTo(ChronoUnit.MILLIS).toString()

    suspend fun zone(): ZoneId = dao.settingsNow()?.body?.timezone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.of("Africa/Lagos")

    /** The rate from [from] to [to] for a trade opened at [at], from the cached rows (calc/FxRates.kt). */
    suspend fun rate(from: String, to: String, at: Instant): BigDecimal? {
        val on = at.atZone(ZoneOffset.UTC).toLocalDate()
        val rows = dao.fxRates(on.minusDays(31).toString(), on.toString()).map { FxRates.Row(it.date, it.base, it.quote, BigDecimal(it.rate)) }
        return FxRates.chooseRate(rows, from, to, on.toString())?.rate
    }

    /**
     * Saves a trade (new or changed) on the phone and queues it. [online] gates the offline rule: a trade
     * the server already has can only be closed offline, not otherwise changed; [closingOnly] says the
     * change is just that.
     */
    /**
     * [baseVersion] is the version the edit was made against (the form's, when it opened). A synced trade's
     * PUT carries it as If-Match, so a change another device made meanwhile is a conflict, not overwritten,
     * even when a sync has already brought that change to this phone.
     */
    suspend fun saveTrade(id: String, put: PutTradeDto, online: Boolean, closingOnly: Boolean = false, baseVersion: Long? = null): TradeDto {
        val existing = dao.tradeNow(id)
        when (TradeRoute.save(existing, online, closingOnly)) {
            TradeRoute.Way.ReadOnlyOffline -> throw SaveRefused(SaveRefused.Reason.ReadOnlyOffline)
            TradeRoute.Way.Api -> return edits.put(existing!!.let { if (baseVersion != null) it.copy(version = baseVersion) else it }, put).orThrow()!!
            TradeRoute.Way.Outbox -> Unit
        }
        val account = dao.accountNow(put.accountId)?.body ?: throw SaveRefused(SaveRefused.Reason.NoAccount)
        val instrument = dao.instrumentNow(put.instrumentId)?.body ?: throw SaveRefused(SaveRefused.Reason.NoInstrument)
        val setup = put.setupId?.let { dao.setupNow(it)?.body }
        val tags = dao.tags().first().map { it.body }
        val opened = Instant.parse(put.openedAt)
        val ctx = LocalTrade.Context(account, instrument, setup, tags, rate(instrument.quoteCcy, account.accountCurrency, opened), zone())
        val local = LocalTrade.build(id, put, ctx, existing?.body, now())

        db.withTransaction {
            // Read again here: a write on its way may have been confirmed since, and the server's version
            // is what this change is now made against.
            val current = dao.tradeNow(id)
            val localOnly = current?.localOnly ?: true
            dao.upsertTrades(listOf(local.toEntity(SyncState.Pending, localOnly).let { it.copy(version = current?.version ?: it.version) }))
            // Only a write that hasn't left takes this change; one already sent leaves it a new write.
            val unsent = dao.unsentWrite(id, WriteKind.TradePut)
            // If-Match: the version this change was made against; none for a trade the server hasn't had.
            val base = if (localOnly) null else current?.version
            dao.upsertWrite(Coalesce.next(unsent, WriteKind.TradePut, id, JbJson.encodeToString(PutTradeDto.serializer(), put), base, now().toEpochMilli()))
        }
        kick()
        return local
    }

    /** Adds an exit for what is left of an open trade; allowed offline for any trade (§9). */
    suspend fun closeTrade(trade: TradeDto, exitId: String, price: String, at: String, online: Boolean): TradeDto {
        val exited = trade.exits.fold(BigDecimal.ZERO) { sum, e -> sum.add(BigDecimal(e.propertySize)) }
        val left = BigDecimal(trade.propertySize).subtract(exited)
        val put = LocalTrade.putOf(trade, stamp()).let {
            it.copy(exits = it.exits + com.wisdomose.journalbuddy.api.models.TradeExitInput(exitId, price, left.stripTrailingZeros().toPlainString(), at))
        }
        return saveTrade(trade.id, put, online, closingOnly = true)
    }

    suspend fun deleteTrade(trade: TradeEntity, online: Boolean) {
        val latest = dao.tradeNow(trade.id) ?: return
        when (TradeRoute.delete(latest, online)) {
            TradeRoute.Way.ReadOnlyOffline -> throw SaveRefused(SaveRefused.Reason.ReadOnlyOffline)
            TradeRoute.Way.Api -> { edits.delete(latest).orThrow(); return }
            TradeRoute.Way.Outbox -> Unit
        }
        val queued = db.withTransaction {
            val current = dao.tradeNow(trade.id) ?: return@withTransaction false
            val shots = dao.screenshotsNow(trade.id)
            val plan = TradeDeletion.plan(current, dao.writesFor(trade.id), now().toEpochMilli())
            plan.drop.forEach { dao.deleteWrite(it) }
            // Never reached the server: its screenshots' writes have nothing to tell it either.
            if (current.localOnly) dao.deleteUnsentWritesFor(shots.map { it.id })
            plan.queue?.let { dao.upsertWrite(it) }
            shots.forEach { it.localPath?.let { p -> java.io.File(p).delete() } }
            dao.deleteScreenshotsOf(listOf(trade.id))
            dao.deleteTrades(listOf(trade.id))
            plan.queue != null
        }
        if (queued) kick()
    }

    /**
     * Retry for a trade made on the phone that the server refused (PLAN.md §9, issue #6): its failed write
     * goes back in the outbox, and so do its screenshots, which follow it. Discard is [deleteTrade].
     */
    suspend fun retryTrade(id: String) {
        db.withTransaction {
            val trade = dao.tradeNow(id) ?: return@withTransaction
            dao.retryWritesFor(id)
            dao.upsertTrades(listOf(trade.copy(sync = SyncState.Pending)))
            val shots = dao.screenshotsNow(id).filter { it.upload == UploadState.Failed && it.localPath?.let { p -> java.io.File(p).exists() } == true }
            if (shots.isNotEmpty()) dao.upsertScreenshots(shots.map { it.copy(upload = UploadState.Local) })
        }
        kick()
    }

    /** The server's trade, or the reason it wasn't saved. */
    private fun TradeEdit.orThrow(): TradeDto? = when (this) {
        is TradeEdit.Ok -> trade
        TradeEdit.Offline -> throw SaveRefused(SaveRefused.Reason.Offline)
        TradeEdit.ChangedElsewhere -> throw SaveRefused(SaveRefused.Reason.ChangedElsewhere)
        is TradeEdit.Failed -> throw SaveRefused(SaveRefused.Reason.Failed)
    }

    /** Screenshots copied into the app's storage ([ScreenshotFiles]); each goes last, in the order picked. */
    suspend fun addScreenshots(tradeId: String, files: List<ScreenshotFiles.Imported>) {
        db.withTransaction {
            val start = (dao.screenshotsNow(tradeId).filter { !it.removed }.maxOfOrNull { it.position } ?: -1) + 1
            dao.upsertScreenshots(files.mapIndexed { i, f ->
                ScreenshotEntity(
                    id = f.id, tradeId = tradeId, position = start + i, timeframeLabel = f.label, contentType = f.contentType,
                    bytes = f.bytes, width = f.width, height = f.height, localPath = f.path, remoteUrl = null,
                    upload = UploadState.Local, version = 0,
                )
            })
        }
        kick()
    }

    /**
     * The §9 rule for a screenshot: offline, only one added offline and not uploaded yet, or any of a trade
     * that hasn't synced, can be changed.
     */
    private suspend fun requireShotEditable(shot: ScreenshotEntity, online: Boolean, moving: Boolean = false) {
        if (online) return
        val trade = dao.tradeNow(shot.tradeId) ?: return
        val ok = if (moving) OfflineRules.canReorderScreenshots(trade, online) else OfflineRules.canEditScreenshot(trade, shot, online)
        if (!ok) throw SaveRefused(SaveRefused.Reason.ReadOnlyOffline)
    }

    suspend fun labelScreenshot(shot: ScreenshotEntity, label: String?, online: Boolean) {
        requireShotEditable(shot, online)
        dao.upsertScreenshots(listOf(shot.copy(timeframeLabel = label, dirty = shot.upload == UploadState.Ready || shot.dirty)))
        kick()
    }

    /** Moves a screenshot to [to] (0-based) among its trade's, shifting the others as the server does. */
    suspend fun moveScreenshot(shot: ScreenshotEntity, to: Int, online: Boolean) {
        requireShotEditable(shot, online, moving = true)
        db.withTransaction {
            val list = dao.screenshotsNow(shot.tradeId).filter { !it.removed }.sortedBy { it.position }.toMutableList()
            val from = list.indexOfFirst { it.id == shot.id }
            if (from < 0) return@withTransaction
            val moved = list.removeAt(from)
            list.add(to.coerceIn(0, list.size), moved)
            dao.upsertScreenshots(list.mapIndexed { i, s ->
                if (s.position == i) s else s.copy(position = i, dirty = s.id == shot.id && s.upload == UploadState.Ready || s.dirty)
            })
        }
        kick()
    }

    suspend fun removeScreenshot(shot: ScreenshotEntity, online: Boolean) {
        requireShotEditable(shot, online)
        db.withTransaction {
            if (shot.upload == UploadState.Ready) {
                dao.upsertScreenshots(listOf(shot.copy(removed = true)))
                dao.upsertWrite(OutboxEntity(kind = WriteKind.ScreenshotRemove, entityId = shot.id, parentId = shot.tradeId, payload = "", baseVersion = shot.version, createdAtMillis = now().toEpochMilli()))
            } else {
                // Not confirmed yet: the server drops an unconfirmed upload by itself within a day.
                shot.localPath?.let { java.io.File(it).delete() }
                dao.deleteScreenshots(listOf(shot.id))
            }
        }
        kick()
    }

    /** Writes a day's review (the whole of it, as PUT /reviews/{date} takes it). */
    suspend fun saveReview(date: LocalDate, body: PutDailyReviewDto, online: Boolean) {
        val existing = dao.reviewNow(date.toString())
        if (!OfflineRules.canWriteReview(existing, online)) throw SaveRefused(SaveRefused.Reason.ReadOnlyOffline)
        val shown = DailyReviewDto(
            date = date.toString(), exists = true, version = existing?.body?.version ?: 0,
            planBias = body.planBias, planNews = body.planNews, planLimits = body.planLimits, wentWell = body.wentWell,
            wentWrong = body.wentWrong, doDifferently = body.doDifferently, sleep = body.sleep, focus = body.focus,
            patience = body.patience, reviewedAt = body.reviewedAt, clientUpdatedAt = body.clientUpdatedAt,
            day = existing?.body?.day ?: ReviewDayDto(trades = 0, closed = 0, netR = "0", tradeIds = emptyList()),
        )
        db.withTransaction {
            // As for trades: read again, a write on its way may have been confirmed since.
            val current = dao.reviewNow(date.toString())
            val localOnly = current?.localOnly ?: true
            val version = current?.body?.version ?: 0
            dao.upsertReviews(listOf(ReviewEntity(date.toString(), shown.copy(version = version), SyncState.Pending, localOnly)))
            val unsent = dao.unsentWrite(date.toString(), WriteKind.ReviewPut)
            val base = if (localOnly) null else version
            dao.upsertWrite(Coalesce.next(unsent, WriteKind.ReviewPut, date.toString(), JbJson.encodeToString(PutDailyReviewDto.serializer(), body), base, now().toEpochMilli()))
        }
        kick()
    }

    suspend fun dismissConflict(note: ConflictNoteEntity) = dao.deleteConflictNote(note.id)

    /**
     * Keeps the server's review of a day read on the review screen, so a later edit goes up against its
     * version. A review with a change still waiting on this phone is left alone: that change goes up
     * first, and a 409 settles it (§9).
     */
    suspend fun keepServerReview(server: DailyReviewDto) {
        if (!server.exists) return
        db.withTransaction {
            val current = dao.reviewNow(server.date)
            if (current != null && current.sync != SyncState.Synced) return@withTransaction
            if (dao.unsentWrite(server.date, WriteKind.ReviewPut) != null) return@withTransaction
            dao.upsertReviews(listOf(ReviewEntity(server.date, server, SyncState.Synced, localOnly = false)))
        }
    }

    suspend fun dismissReviewNote(note: ReviewNoteEntity) = dao.deleteReviewNote(note.id)

    /** Trades, reviews and screenshots that exist only on this phone, for the sign-out warning. */
    suspend fun unsyncedTrades(): List<TradeEntity> = dao.unsyncedTradesNow()

    /** Everything of the signed-in user's, on signing out or when another user signs in. */
    suspend fun wipe(files: java.io.File) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        db.clearAllTables()
        files.deleteRecursively()
        Unit
    }
}
