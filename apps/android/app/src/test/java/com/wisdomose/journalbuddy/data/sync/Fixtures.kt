package com.wisdomose.journalbuddy.data.sync

import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.DailyReviewDto
import com.wisdomose.journalbuddy.api.models.FxRateDto
import com.wisdomose.journalbuddy.api.models.MeDto
import com.wisdomose.journalbuddy.api.models.PutDailyReviewDto
import com.wisdomose.journalbuddy.api.models.PutTradeDto
import com.wisdomose.journalbuddy.api.models.ReviewDayDto
import com.wisdomose.journalbuddy.api.models.ScreenshotDto
import com.wisdomose.journalbuddy.api.models.ScreenshotUploadDto
import com.wisdomose.journalbuddy.api.models.ScreenshotUploadRequestDto
import com.wisdomose.journalbuddy.api.models.SyncDeletedDto
import com.wisdomose.journalbuddy.api.models.SyncDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.db.OutboxEntity
import com.wisdomose.journalbuddy.data.db.ScreenshotEntity
import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.db.UploadState
import com.wisdomose.journalbuddy.data.db.WriteKind
import com.wisdomose.journalbuddy.data.db.WriteState
import com.wisdomose.journalbuddy.data.db.toEntity
import java.io.File

fun trade(id: String, version: Long = 1, deletedAt: String? = null, notes: String? = null, realizedR: String? = null) = TradeDto(
    id = id, version = version, accountId = "acc", accountName = "IC Markets", accountCurrency = "USD",
    instrumentId = "eurusd", symbol = "EURUSD", setupId = null, setupName = null, variantId = null, variantKey = null,
    variantName = null, direction = TradeDto.Direction.long, status = TradeDto.Status.open, entryPrice = "1.1",
    stopPrice = "1.095", stopPriceInitial = "1.095", targetPrice = "1.11", exitPrice = null, propertySize = "0.1",
    openedAt = "2026-12-15T08:00:00.000Z", closedAt = null, tradingDay = "2026-12-15", session = TradeDto.Session.london,
    commission = "0", swapFunding = "0", leverage = null, source = TradeDto.Source.manual, externalId = null,
    brokerPnl = null, fxRateUsed = "1", riskMode = TradeDto.RiskMode.pct, riskValue = "0.5", riskAmount = "50.00",
    plannedR = "2.00", realizedR = realizedR, stopPips = "50.0", targetPips = "100.0", resultPips = null,
    grossPnl = null, netPnl = null, result = null, ruleBreaks = emptyList(), ruleChecks = emptyList(),
    exits = emptyList(), tags = emptyList(), screenshots = emptyList(), events = emptyList(), notes = notes,
    clientUpdatedAt = null, createdAt = "2026-12-15T08:00:00.000Z", updatedAt = "2026-12-15T08:00:00.000Z",
    deletedAt = deletedAt,
)

fun account(id: String) = AccountDto(
    id = id, name = "Acc $id", broker = null, platform = null, accountCurrency = "USD", source = AccountDto.Source.manual,
    startingBalance = "10000", archived = false, equity = "10000", closedNet = "0", deposits = "0", withdrawals = "0",
    closedTrades = 0, openTrades = 0, version = 1, createdAt = "2026-12-01T00:00:00.000Z",
)

fun review(date: String) = DailyReviewDto(
    date = date, exists = true, version = 1, planBias = "bias", planNews = null, planLimits = null, wentWell = null,
    wentWrong = null, doDifferently = null, sleep = null, focus = null, patience = null, reviewedAt = null,
    clientUpdatedAt = null, day = ReviewDayDto(trades = 0, closed = 0, netR = "0", tradeIds = emptyList()),
)

fun page(
    cursor: String,
    hasMore: Boolean = false,
    trades: List<TradeDto> = emptyList(),
    accounts: List<AccountDto> = emptyList(),
    reviews: List<DailyReviewDto> = emptyList(),
    deleted: List<SyncDeletedDto> = emptyList(),
) = SyncDto(
    cursor = cursor, hasMore = hasMore, trades = trades, accounts = accounts, transactions = emptyList(), setups = emptyList(),
    tags = emptyList(), folders = emptyList(), instruments = emptyList(), settings = null, reviews = reviews, deleted = deleted,
)

fun put(notes: String? = null, clientUpdatedAt: String = "2026-12-15T09:00:00.000Z") = PutTradeDto(
    accountId = "acc", instrumentId = "eurusd", direction = PutTradeDto.Direction.long, entryPrice = "1.1",
    stopPrice = "1.095", propertySize = "0.1", openedAt = "2026-12-15T08:00:00.000Z", exits = emptyList(),
    clientUpdatedAt = clientUpdatedAt, riskMode = PutTradeDto.RiskMode.pct, riskValue = "0.5", notes = notes,
)

fun putWrite(seq: Long, tradeId: String, baseVersion: Long?, notes: String? = null) = OutboxEntity(
    seq = seq, kind = WriteKind.TradePut, entityId = tradeId,
    payload = JbJson.encodeToString(PutTradeDto.serializer(), put(notes)), baseVersion = baseVersion, createdAtMillis = seq,
)

fun screenshotDto(id: String, tradeId: String, position: Long = 0) = ScreenshotDto(
    id = id, tradeId = tradeId, status = ScreenshotDto.Status.ready, url = "https://r2/$id", contentType = "image/png",
    bytes = 10, width = 1, height = 1, timeframeLabel = null, position = position, version = 1,
)

/** An in-memory [OutboxStore] and [SyncStore] doing what [com.wisdomose.journalbuddy.data.db.RoomStore] does. */
class FakeStore : OutboxStore, SyncStore, com.wisdomose.journalbuddy.data.journal.SyncedTradeStore {
    val trades = linkedMapOf<String, TradeEntity>()
    val outbox = mutableListOf<OutboxEntity>()
    val notes = mutableListOf<Pair<String, String>>()
    val shots = linkedMapOf<String, ScreenshotEntity>()
    val reviews = linkedMapOf<String, DailyReviewDto>()
    val accounts = linkedMapOf<String, AccountDto>()
    var storedCursor: String? = null
    val rates = mutableListOf<FxRateDto>()

    override suspend fun earliestRateDay(): java.time.LocalDate? =
        trades.values.filter { it.status == "open" || it.sync != SyncState.Synced }.minOfOrNull { it.openedAtMillis }
            ?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate() }

    override suspend fun writes() = outbox.filter { it.state != WriteState.Failed }.sortedBy { it.seq }
    private fun replace(write: OutboxEntity) {
        val i = outbox.indexOfFirst { it.seq == write.seq }
        if (i >= 0) outbox[i] = write
    }
    /** Like RoomStore's UPDATE … WHERE seq: only the stored row's state changes; false when it is gone. */
    private fun update(seq: Long, change: (OutboxEntity) -> OutboxEntity): Boolean {
        val i = outbox.indexOfFirst { it.seq == seq }
        if (i >= 0) outbox[i] = change(outbox[i])
        return i >= 0
    }
    /** Runs just before a claim, as a save on the phone could between the outbox reading a write and claiming it. */
    var beforeClaim: suspend (OutboxEntity) -> Unit = {}
    override suspend fun claim(write: OutboxEntity): OutboxEntity? {
        beforeClaim(write)
        val row = outbox.firstOrNull { it.seq == write.seq && it.state != WriteState.Failed } ?: return null
        update(row.seq) { it.copy(state = WriteState.Sent, attempts = it.attempts + 1) }
        return outbox.first { it.seq == row.seq }
    }
    /** What Journal does on a save: merge into the item's newest write that hasn't left, or queue a new one. */
    fun save(write: OutboxEntity) {
        val unsent = outbox.filter { it.entityId == write.entityId && it.kind == write.kind && it.state == WriteState.Pending }.maxByOrNull { it.seq }
        if (unsent != null) replace(unsent.copy(payload = write.payload)) else outbox += write.copy(seq = (outbox.maxOfOrNull { it.seq } ?: 0) + 1)
    }
    override suspend fun backToPending(write: OutboxEntity, error: String) { update(write.seq) { it.copy(state = WriteState.Pending, lastError = error) } }
    override suspend fun markFailed(write: OutboxEntity, error: String) {
        if (update(write.seq) { it.copy(state = WriteState.Failed, lastError = error) }) {
            val later = outbox.filter { it.entityId == write.entityId && it.kind == write.kind && it.seq > write.seq && it.state == WriteState.Pending }
            later.maxByOrNull { it.seq }?.let { newest -> update(write.seq) { it.copy(payload = newest.payload) } }
            outbox.removeAll { w -> later.any { it.seq == w.seq } }
            trades[write.entityId]?.let { trades[it.id] = it.copy(sync = SyncState.Failed) }
        }
    }
    override suspend fun failedWrites() = outbox.filter { it.state == WriteState.Failed }.sortedBy { it.seq }

    /** Days whose review was written on the phone and never reached the server. */
    val localReviews = mutableSetOf<String>()
    val reviewNotes = mutableListOf<Pair<String, String>>()
    override suspend fun review(date: String) = reviews[date]?.let {
        com.wisdomose.journalbuddy.data.db.ReviewEntity(date, it, SyncState.Pending, localOnly = date in localReviews)
    }
    override suspend fun reviewConflict(write: OutboxEntity, server: DailyReviewDto) {
        val writes = outbox.filter { it.entityId == write.entityId && it.kind == WriteKind.ReviewPut }
        reviewNotes += write.entityId to (writes + write).maxBy { it.seq }.payload
        outbox.removeAll { it.entityId == write.entityId && it.kind == WriteKind.ReviewPut }
        reviews[server.date] = server
        localReviews -= server.date
    }
    override suspend fun remove(write: OutboxEntity) { outbox.removeAll { it.seq == write.seq } }

    override suspend fun tradeConfirmed(write: OutboxEntity, server: TradeDto) {
        remove(write)
        val waiting = outbox.filter { it.entityId == write.entityId }
        if (waiting.isEmpty()) trades[server.id] = server.toEntity(SyncState.Synced, localOnly = false)
        else {
            waiting.forEach { replace(it.copy(baseVersion = server.version)) }
            trades[server.id]?.let { trades[server.id] = it.copy(version = server.version, localOnly = false) }
        }
    }

    override suspend fun tradeConflict(write: OutboxEntity, server: TradeDto?) {
        val writes = outbox.filter { it.entityId == write.entityId }
        (writes + write).filter { it.kind == WriteKind.TradePut }.maxByOrNull { it.seq }?.let { notes += write.entityId to it.payload }
        outbox.removeAll { it.entityId == write.entityId }
        if (server != null) trades[server.id] = server.toEntity(SyncState.Synced, localOnly = false) else trades.remove(write.entityId)
    }

    override suspend fun tradeSaved(server: TradeDto) {
        outbox.removeAll { it.entityId == server.id && it.state != WriteState.Sent }
        trades[server.id] = server.toEntity(SyncState.Synced, localOnly = false)
    }

    override suspend fun tradeSaveConflict(tradeId: String, local: String, server: TradeDto?) {
        notes += tradeId to local
        if (server == null) return
        outbox.removeAll { it.entityId == tradeId && it.state != WriteState.Sent }
        trades[tradeId] = server.toEntity(SyncState.Synced, localOnly = false)
    }

    override suspend fun tradeGone(tradeId: String) {
        trades.remove(tradeId)
        outbox.removeAll { it.entityId == tradeId }
    }

    override suspend fun trade(id: String) = trades[id]
    override suspend fun screenshotsToSend() = shots.values.filter { !it.removed && it.upload != UploadState.Failed && (it.upload != UploadState.Ready || it.dirty) }
    override suspend fun screenshotUploaded(shot: ScreenshotEntity) { shots[shot.id] = shots.getValue(shot.id).copy(upload = UploadState.Uploaded) }
    override suspend fun screenshotReady(shot: ScreenshotEntity, server: ScreenshotDto) {
        shots[shot.id] = shots.getValue(shot.id).copy(upload = UploadState.Ready, remoteUrl = server.url, version = server.version, dirty = shot.dirty)
    }
    override suspend fun screenshotFailed(shot: ScreenshotEntity) { shots[shot.id] = shots.getValue(shot.id).copy(upload = UploadState.Failed) }
    override suspend fun screenshotGone(id: String) { shots.remove(id) }
    override suspend fun reviewConfirmed(write: OutboxEntity, server: DailyReviewDto) {
        remove(write)
        val waiting = outbox.filter { it.entityId == write.entityId && it.kind == WriteKind.ReviewPut }
        if (waiting.isEmpty()) reviews[server.date] = server else waiting.forEach { replace(it.copy(baseVersion = server.version)) }
    }

    override suspend fun cursor() = storedCursor
    override suspend fun clearCursor() { storedCursor = null }
    override suspend fun applyPage(page: SyncDto): PagePlan {
        val plan = SyncPage.plan(page, outbox.filter { it.kind == WriteKind.TradePut }.map { it.entityId }.toSet(), outbox.filter { it.kind == WriteKind.ReviewPut }.map { it.entityId }.toSet())
        plan.deleteTrades.forEach { trades.remove(it); outbox.removeAll { w -> w.entityId == it } }
        plan.trades.forEach { trades[it.id] = it.toEntity(SyncState.Synced, localOnly = false) }
        plan.accounts.forEach { accounts[it.id] = it }
        plan.deleteAccounts.forEach { accounts.remove(it) }
        plan.reviews.forEach { reviews[it.date] = it }
        storedCursor = plan.cursor
        return plan
    }
    override suspend fun saveFxRates(rows: List<FxRateDto>) { rates += rows }
}

/** A [Gateway] whose answers the test sets, recording every call. */
class FakeGateway : Gateway {
    val calls = mutableListOf<String>()
    var putTrade: (String, PutTradeDto, Long?) -> Outcome<TradeDto> = { id, _, ifMatch -> Outcome.Ok(trade(id, version = (ifMatch ?: 0) + 1)) }
    var putBytes: (String) -> Outcome<Unit> = { Outcome.Ok(Unit) }
    var confirm: (String) -> Outcome<ScreenshotDto> = { id -> Outcome.Ok(screenshotDto(id, "t1")) }
    var uploadUrl: (ScreenshotUploadRequestDto) -> Outcome<ScreenshotUploadDto> = { r ->
        Outcome.Ok(ScreenshotUploadDto(screenshotDto(r.id, "t1").copy(status = ScreenshotDto.Status.pending), "https://r2/upload/${r.id}", "2026-12-15T10:00:00Z"))
    }
    var putReview: (String, PutDailyReviewDto, Long?) -> Outcome<DailyReviewDto> = { date, _, ifMatch -> Outcome.Ok(review(date).copy(version = (ifMatch ?: 0) + 1)) }
    var pages: MutableList<Outcome<SyncDto>> = mutableListOf()
    var rates: (String, String) -> Outcome<List<FxRateDto>> = { _, _ -> Outcome.Ok(emptyList()) }
    val contentTypes = mutableListOf<String>()

    override suspend fun putTrade(id: String, body: PutTradeDto, ifMatch: Long?): Outcome<TradeDto> {
        calls += "PUT /trades/$id If-Match=$ifMatch clientUpdatedAt=${body.clientUpdatedAt}"
        return putTrade.invoke(id, body, ifMatch)
    }
    var deleteTrade: (String, Long?) -> Outcome<Unit> = { _, _ -> Outcome.Ok(Unit) }
    var getTrade: (String) -> Outcome<TradeDto> = { id -> Outcome.Ok(trade(id, version = 9, notes = "server")) }
    var getReview: (String) -> Outcome<DailyReviewDto> = { date -> Outcome.Ok(review(date).copy(version = 9, wentWell = "server")) }
    override suspend fun getTrade(id: String): Outcome<TradeDto> { calls += "GET /trades/$id"; return getTrade.invoke(id) }
    override suspend fun getReview(date: String): Outcome<DailyReviewDto> { calls += "GET /reviews/$date"; return getReview.invoke(date) }
    override suspend fun deleteTrade(id: String, ifMatch: Long?): Outcome<Unit> { calls += "DELETE /trades/$id If-Match=$ifMatch"; return deleteTrade.invoke(id, ifMatch) }
    override suspend fun uploadUrl(tradeId: String, request: ScreenshotUploadRequestDto): Outcome<ScreenshotUploadDto> {
        calls += "upload-url ${request.id}"
        return uploadUrl.invoke(request)
    }
    override suspend fun putBytes(url: String, file: File, contentType: String): Outcome<Unit> {
        calls += "PUT $url"
        contentTypes += contentType
        return putBytes.invoke(url)
    }
    override suspend fun confirmScreenshot(tradeId: String, id: String): Outcome<ScreenshotDto> { calls += "confirm $id"; return confirm.invoke(id) }
    override suspend fun updateScreenshot(tradeId: String, id: String, label: String?, position: Long?): Outcome<ScreenshotDto> {
        calls += "PATCH $id label=$label position=$position"
        return Outcome.Ok(screenshotDto(id, tradeId, position ?: 0).copy(timeframeLabel = label))
    }
    override suspend fun deleteScreenshot(tradeId: String, id: String): Outcome<Unit> { calls += "DELETE screenshot $id"; return Outcome.Ok(Unit) }
    override suspend fun putReview(date: String, body: PutDailyReviewDto, ifMatch: Long?): Outcome<DailyReviewDto> {
        calls += "PUT /reviews/$date If-Match=$ifMatch"
        return putReview.invoke(date, body, ifMatch)
    }
    override suspend fun sync(since: String?): Outcome<SyncDto> {
        calls += "GET /sync since=$since"
        return if (pages.isEmpty()) Outcome.Ok(page("c-${calls.size}")) else pages.removeAt(0)
    }
    override suspend fun fxRates(from: String, to: String): Outcome<List<FxRateDto>> { calls += "GET /fx-rates $from $to"; return rates.invoke(from, to) }
    override suspend fun me(): Outcome<MeDto> = Outcome.Ok(MeDto("u1", "a@b.c", "A", true))
}

fun localShot(id: String, tradeId: String, path: String, position: Int = 0) = ScreenshotEntity(
    id = id, tradeId = tradeId, position = position, timeframeLabel = "H4", contentType = "image/png", bytes = 3,
    width = 1, height = 1, localPath = path, remoteUrl = null, upload = UploadState.Local, version = 0,
)
