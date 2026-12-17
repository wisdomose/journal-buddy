package com.wisdomose.journalbuddy.ui.log

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.InstrumentDto
import com.wisdomose.journalbuddy.api.models.LimitsDto
import com.wisdomose.journalbuddy.api.models.PutTradeDto
import com.wisdomose.journalbuddy.api.models.RuleCheckInput
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.TagDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.TradeExitInput
import com.wisdomose.journalbuddy.api.models.VariantDto
import com.wisdomose.journalbuddy.calc.Preview
import com.wisdomose.journalbuddy.calc.TradeMath
import com.wisdomose.journalbuddy.data.UuidV7
import com.wisdomose.journalbuddy.data.db.Meta
import com.wisdomose.journalbuddy.data.db.ScreenshotEntity
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.journal.OfflineRules
import com.wisdomose.journalbuddy.data.journal.SaveRefused
import com.wisdomose.journalbuddy.data.journal.ScreenshotFiles
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.main.LogTradeRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** A screenshot in the sheet: one the trade already has, or one picked here and not saved yet. */
data class Shot(val id: String, val path: String?, val url: String?, val label: String?, val existing: ScreenshotEntity? = null, val draft: ScreenshotFiles.Imported? = null)

/** Why the last save or screenshot pick didn't go through. */
enum class LogError { LoadFailed, ReadOnlyOffline, NoAccount, NoInstrument, Offline, ChangedElsewhere, SaveFailed, ShotsFailed }

/**
 * Log trade (PLAN.md §1, §8): the form, the risk line worked out as it is typed (calc/Preview.kt, with the
 * cached instruments and FX rates), and saving through [com.wisdomose.journalbuddy.data.journal.Journal].
 *
 * Everything the sheet shows is snapshot state, so the risk line is derived from it in one place
 * ([preview]); the only work done in the background is looking up the FX rate.
 */
class LogTradeViewModel(c: AppContainer, private val request: LogTradeRequest) : JournalViewModel(c) {
    var accounts by mutableStateOf<List<AccountDto>>(emptyList()); private set
    var instruments by mutableStateOf<List<InstrumentDto>>(emptyList()); private set
    var setups by mutableStateOf<List<SetupDto>>(emptyList()); private set
    var tags by mutableStateOf<List<TagDto>>(emptyList()); private set
    var recentSymbols by mutableStateOf<List<String>>(emptyList()); private set

    val editing: Boolean get() = request.editId != null
    private val tradeId: String = request.editId ?: UuidV7.new()
    private var original: TradeDto? = null
    /** The trade being edited, as stored: whether it has synced decides what can change offline (§9). */
    private var stored: TradeEntity? = null

    var accountId by mutableStateOf<String?>(null)
    var instrumentId by mutableStateOf<String?>(null)
    var direction by mutableStateOf(TradeMath.Direction.LONG)
    var entry by mutableStateOf("")
    var stop by mutableStateOf("")
    var target by mutableStateOf("")
    var setupId by mutableStateOf<String?>(null); private set
    var variantId by mutableStateOf<String?>(null); private set
    var sizing by mutableStateOf(Preview.Sizing.Pct); private set
    var sizeValue by mutableStateOf(""); private set
    /** The user changed the size away from the setup's own risk (Change risk). */
    private var sizeOverridden = false
    val followed = mutableStateListOf<String>()
    var notes by mutableStateOf("")
    val tagIds = mutableStateListOf<String>()
    var openedDate by mutableStateOf<LocalDate?>(null)
    var openedTime by mutableStateOf("")
    var commission by mutableStateOf("")
    var swap by mutableStateOf("")
    val shots = mutableStateListOf<Shot>()

    /** The FX rate from the pair's quote currency to the account's, for the day the trade opened. */
    private var rate by mutableStateOf<BigDecimal?>(null)
    private var rateLooked by mutableStateOf(false)
    /** Syncs finished while the sheet is open: a missing rate is looked for again after each. */
    private var syncsDone by mutableStateOf(0)
    private var lastRateKey: RateKey? = null
    /** The prices are in but there is no rate to size them with. */
    val rateMissing: Boolean get() = rateLooked && rate == null && entry.decimalOrNull() != null && stop.decimalOrNull() != null

    /** An edit whose trade couldn't be read: saving it could overwrite what the trade has. */
    private var loadFailed = false

    /** The risk line for the size as set. */
    val line: Preview.Line? by derivedStateOf { preview(sizing, sizeValue) }

    var saving by mutableStateOf(false); private set
    var error by mutableStateOf<LogError?>(null); private set
    var ready by mutableStateOf(false); private set

    init {
        viewModelScope.launch {
            try {
                accounts = dao.accounts().first().map { it.body }.filter { !it.archived }
                instruments = dao.instruments().first().map { it.body }
                setups = dao.setups().first().map { it.body }.filter { !it.archived }
                stored = request.editId?.let { dao.tradeNow(it) }
                val source = (request.editId ?: request.copyOf)?.let { dao.tradeNow(it)?.body }
                if (source != null) fill(source, copy = request.copyOf != null)
                else {
                    accountId = dao.meta(Meta.SELECTED_ACCOUNT)?.takeIf { id -> accounts.any { it.id == id } } ?: accounts.firstOrNull()?.id
                }
                if (request.editId != null) {
                    dao.screenshotsNow(request.editId).filter { !it.removed }.sortedBy { it.position }.forEach {
                        shots += Shot(it.id, it.localPath, it.remoteUrl, it.timeframeLabel, existing = it)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Loading Log trade failed", e)
                loadFailed = request.editId != null
                error = LogError.LoadFailed
            }
            if (openedDate == null) now()
            ready = true
        }
        // Kept current while the sheet is open: a sync can change equity or add instruments.
        viewModelScope.launch { dao.accounts().collect { rows -> accounts = rows.map { it.body }.filter { !it.archived } } }
        viewModelScope.launch { dao.instruments().collect { rows -> instruments = rows.map { it.body } } }
        viewModelScope.launch { dao.setups().collect { rows -> setups = rows.map { it.body }.filter { !it.archived } } }
        viewModelScope.launch { dao.tags().collect { rows -> tags = rows.map { it.body } } }
        viewModelScope.launch { dao.trades().collect { rows -> recentSymbols = rows.map { it.instrumentId }.distinct().take(4) } }
        viewModelScope.launch {
            sync.map { it.running }.distinctUntilChanged().drop(1).filter { !it }.collect { syncsDone++ }
        }
        viewModelScope.launch {
            snapshotFlow { RateKey(instrument()?.quoteCcy, account()?.accountCurrency, (openedAt() ?: Instant.now()).atZone(ZoneOffset.UTC).toLocalDate(), syncsDone) }
                .distinctUntilChanged()
                .collectLatest { key -> lookUpRate(key) }
        }
    }

    private data class RateKey(val from: String?, val to: String?, val day: LocalDate, val syncs: Int)

    private suspend fun lookUpRate(key: RateKey) {
        val sameRate = lastRateKey?.copy(syncs = key.syncs) == key
        lastRateKey = key
        if (sameRate && rate != null) return
        // Another pair, account or day: the old rate must not size the trade while the new one is found.
        rate = null
        rateLooked = false
        if (key.from == null || key.to == null) return
        rate = try {
            c.journal.rate(key.from, key.to, key.day.atStartOfDay(ZoneOffset.UTC).toInstant())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "FX rate lookup failed", e)
            null
        }
        rateLooked = true
    }

    private fun now() {
        val at = ZonedDateTime.now(zone)
        openedDate = at.toLocalDate()
        openedTime = at.toLocalTime().truncatedTo(ChronoUnit.MINUTES).toString()
    }

    private fun fill(t: TradeDto, copy: Boolean) {
        original = if (copy) null else t
        accountId = t.accountId
        instrumentId = t.instrumentId
        direction = if (t.direction == TradeDto.Direction.short) TradeMath.Direction.SHORT else TradeMath.Direction.LONG
        entry = t.entryPrice
        stop = t.stopPrice ?: ""
        target = t.targetPrice ?: ""
        setupId = t.setupId
        variantId = t.variantId
        // A logged trade keeps its size unless it is changed here.
        sizing = Preview.Sizing.Lots
        sizeValue = t.propertySize
        sizeOverridden = true
        followed.clear()
        followed += t.ruleChecks.filter { it.followed }.map { ruleKey(it.setupRuleId, it.variantRuleChangeId) }
        notes = t.notes ?: ""
        tagIds.clear(); tagIds += t.tags.map { it.id }
        commission = t.commission.decimalOrNull()?.takeIf { it.signum() != 0 }?.let { t.commission } ?: ""
        swap = t.swapFunding.decimalOrNull()?.takeIf { it.signum() != 0 }?.let { t.swapFunding } ?: ""
        if (!copy) {
            val at = Instant.parse(t.openedAt).atZone(zone)
            openedDate = at.toLocalDate()
            openedTime = at.toLocalTime().truncatedTo(ChronoUnit.MINUTES).toString()
        }
    }

    fun account(): AccountDto? = accounts.firstOrNull { it.id == accountId }
    fun instrument(): InstrumentDto? = instruments.firstOrNull { it.id == instrumentId }
    fun setup(): SetupDto? = setups.firstOrNull { it.id == setupId }
    fun variant(): VariantDto? = setup()?.let { s -> s.variants.firstOrNull { it.id == variantId } ?: s.variants.firstOrNull { it.status == VariantDto.Status.main } }
    fun limits(): LimitsDto? = variant()?.limits ?: setup()?.limits

    fun chooseSetup(setup: SetupDto?, variant: VariantDto?) {
        setupId = setup?.id
        variantId = variant?.id
        followed.clear()
        if (!sizeOverridden) applySetupRisk()
    }

    /** With a setup, the size follows its risk limit until changed (the frames' "B's fixed $150"). */
    private fun applySetupRisk() {
        val l = limits() ?: return
        sizing = if (l.riskMode == LimitsDto.RiskMode.amount) Preview.Sizing.Amount else Preview.Sizing.Pct
        sizeValue = l.riskValue
    }

    fun useSize(mode: Preview.Sizing, value: String) {
        sizing = mode
        sizeValue = value
        sizeOverridden = true
    }

    fun openedAt(): Instant? {
        val d = openedDate ?: return null
        val t = runCatching { LocalTime.parse(openedTime.trim()) }.getOrNull() ?: return null
        return d.atTime(t).atZone(zone).toInstant()
    }

    /**
     * What sizing by [mode] and [value] comes to with the prices as typed: the risk line, and Change risk's
     * result for the value being tried there. Null until there is enough to work it out.
     */
    fun preview(mode: Preview.Sizing, value: String): Preview.Line? {
        val acc = account() ?: return null
        val ins = instrument() ?: return null
        val e = entry.decimalOrNull() ?: return null
        val s = stop.decimalOrNull() ?: return null
        val v = value.decimalOrNull() ?: return null
        val r = rate ?: return null
        return try {
            Preview.line(
                equity = BigDecimal(acc.equity), sizing = mode, value = v, direction = direction, entry = e, stop = s, target = target.decimalOrNull(),
                specs = Preview.Specs(BigDecimal(ins.contractSize), BigDecimal(ins.sizeStep), BigDecimal(ins.pipSize)), rate = r,
            )
        } catch (x: ArithmeticException) {
            null
        } catch (x: NumberFormatException) {
            null
        }
    }

    /** The setup's risk limit as money; null without a setup. */
    fun limitMoney(): BigDecimal? {
        val l = limits() ?: return null
        val acc = account() ?: return null
        val value = l.riskValue.decimalOrNull() ?: return null
        val equity = acc.equity.decimalOrNull() ?: return null
        return Preview.limitMoney(equity, if (l.riskMode == LimitsDto.RiskMode.amount) TradeMath.RiskMode.AMOUNT else TradeMath.RiskMode.PCT, value)
    }

    /** The limit, when the risk line goes over it. */
    fun overLimit(): BigDecimal? {
        val risk = line?.riskAmount ?: return null
        return limitMoney()?.takeIf { risk > it }
    }

    val canSave: Boolean get() = !saving && !loadFailed && line != null && openedAt() != null

    fun addPicked(uris: List<Uri>) {
        viewModelScope.launch {
            try {
                c.screenshotFiles.import(uris).forEach { shots += Shot(it.id, it.path, null, null, draft = it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Importing screenshots failed", e)
                error = LogError.ShotsFailed
            }
        }
    }

    /** A screenshot the trade already had can't be relabelled or removed offline once it has synced (§9). */
    fun canEditShot(shot: Shot, online: Boolean): Boolean {
        val trade = stored ?: return true
        val existing = shot.existing ?: return true
        return OfflineRules.canEditScreenshot(trade, existing, online)
    }

    fun canReorderShots(online: Boolean): Boolean = stored?.let { OfflineRules.canReorderScreenshots(it, online) } ?: true

    fun label(shot: Shot, label: String?) {
        val i = shots.indexOfFirst { it.id == shot.id }
        if (i >= 0) shots[i] = shots[i].copy(label = label)
    }

    fun move(shot: Shot, by: Int) {
        val i = shots.indexOfFirst { it.id == shot.id }
        if (i < 0) return
        val j = (i + by).coerceIn(0, shots.lastIndex)
        if (i == j) return
        shots.add(j, shots.removeAt(i))
    }

    fun remove(shot: Shot) {
        shots.removeAll { it.id == shot.id }
        shot.draft?.let { java.io.File(it.path).delete() }
    }

    fun save(onSaved: () -> Unit) {
        val acc = account() ?: return
        val ins = instrument() ?: return
        val l = line ?: return
        val opened = openedAt() ?: return
        val entryPrice = entry.decimalOrNull() ?: return
        val stopPrice = stop.decimalOrNull() ?: return
        saving = true
        error = null
        viewModelScope.launch {
            try {
                val variant = variant()
                val put = PutTradeDto(
                    accountId = acc.id,
                    instrumentId = ins.id,
                    direction = if (direction == TradeMath.Direction.SHORT) PutTradeDto.Direction.short else PutTradeDto.Direction.long,
                    entryPrice = entryPrice.toPlainString(),
                    stopPrice = stopPrice.toPlainString(),
                    propertySize = l.size.toPlainString(),
                    openedAt = opened.truncatedTo(ChronoUnit.MILLIS).toString(),
                    exits = original?.exits.orEmpty().map { TradeExitInput(it.id, it.price, it.propertySize, it.at) },
                    clientUpdatedAt = c.journal.stamp(),
                    setupId = setupId,
                    variantId = variant?.id,
                    targetPrice = target.decimalOrNull()?.toPlainString(),
                    riskMode = when (sizing) {
                        Preview.Sizing.Pct -> PutTradeDto.RiskMode.pct
                        Preview.Sizing.Amount -> PutTradeDto.RiskMode.amount
                        Preview.Sizing.Lots -> original?.riskMode?.let { m -> PutTradeDto.RiskMode.entries.firstOrNull { it.value == m.value } }
                    },
                    riskValue = if (sizing == Preview.Sizing.Lots) original?.riskValue else sizeValue.decimalOrNull()?.toPlainString(),
                    commission = commission.decimalOrNull()?.toPlainString(),
                    swapFunding = swap.decimalOrNull()?.toPlainString(),
                    leverage = original?.leverage,
                    notes = notes.trim().takeIf { it.isNotEmpty() },
                    tagIds = tagIds.toList(),
                    ruleChecks = if (setupId == null) emptyList() else variant?.effectiveRules.orEmpty().map {
                        RuleCheckInput(ruleKey(it.setupRuleId, it.variantRuleChangeId) in followed, it.setupRuleId, it.variantRuleChangeId)
                    },
                )
                c.journal.saveTrade(tradeId, put, online.value, baseVersion = stored?.version)
                // Screenshots: removals, labels and order of the ones it had, then the new ones, last.
                val kept = shots.mapNotNull { it.existing?.let { e -> it to e } }
                val keptIds = kept.map { it.second.id }.toSet()
                dao.screenshotsNow(tradeId).filter { !it.removed && it.id !in keptIds }.forEach { c.journal.removeScreenshot(it, online.value) }
                kept.forEachIndexed { i, (shot, e) ->
                    if (shot.label != e.timeframeLabel) c.journal.labelScreenshot(dao.screenshotNow(e.id) ?: e, shot.label, online.value)
                    if (e.position != i) c.journal.moveScreenshot(dao.screenshotNow(e.id) ?: e, i, online.value)
                }
                val drafts = shots.mapNotNull { s -> s.draft?.copy(label = s.label) }
                if (drafts.isNotEmpty()) c.journal.addScreenshots(tradeId, drafts)
                onSaved()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SaveRefused) {
                error = when (e.reason) {
                    SaveRefused.Reason.ReadOnlyOffline -> LogError.ReadOnlyOffline
                    SaveRefused.Reason.NoAccount -> LogError.NoAccount
                    SaveRefused.Reason.NoInstrument -> LogError.NoInstrument
                    SaveRefused.Reason.Offline -> LogError.Offline
                    SaveRefused.Reason.ChangedElsewhere -> LogError.ChangedElsewhere
                    SaveRefused.Reason.Failed -> LogError.SaveFailed
                }
            } catch (e: Exception) {
                Log.e(TAG, "Saving the trade failed", e)
                error = LogError.SaveFailed
            } finally {
                saving = false
            }
        }
    }

    /** Drafts picked and never saved are deleted with the sheet. */
    fun discard() {
        shots.mapNotNull { it.draft }.forEach { java.io.File(it.path).delete() }
    }

    companion object {
        private const val TAG = "LogTrade"
        fun ruleKey(setupRuleId: String?, changeId: String?) = changeId ?: setupRuleId ?: ""
    }
}

/** Is [this] a number the inputs accept: commas allowed as thousands separators. */
fun String.decimalOrNull(): BigDecimal? = trim().replace(",", "").takeIf { it.isNotEmpty() }?.let { runCatching { BigDecimal(it) }.getOrNull() }

fun TagDto.isMood() = kind == TagDto.Kind.mood
