package com.wisdomose.journalbuddy.ui.log

import android.net.Uri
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
import com.wisdomose.journalbuddy.api.models.VariantDto
import com.wisdomose.journalbuddy.calc.Preview
import com.wisdomose.journalbuddy.calc.TradeMath
import com.wisdomose.journalbuddy.data.UuidV7
import com.wisdomose.journalbuddy.data.db.Meta
import com.wisdomose.journalbuddy.data.db.ScreenshotEntity
import com.wisdomose.journalbuddy.data.journal.SaveRefused
import com.wisdomose.journalbuddy.data.journal.ScreenshotFiles
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.main.LogTradeRequest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** A screenshot in the sheet: one the trade already has, or one picked here and not saved yet. */
data class Shot(val id: String, val path: String?, val url: String?, val label: String?, val existing: ScreenshotEntity? = null, val draft: ScreenshotFiles.Imported? = null)

/**
 * Log trade (PLAN.md §1, §8): the form, the risk line worked out as it is typed (calc/Preview.kt, with the
 * cached instruments and FX rates), and saving through [com.wisdomose.journalbuddy.data.journal.Journal].
 */
class LogTradeViewModel(c: AppContainer, private val request: LogTradeRequest) : JournalViewModel(c) {
    val accounts = dao.accounts().map { rows -> rows.map { it.body }.filter { !it.archived } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val instruments = dao.instruments().map { rows -> rows.map { it.body } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val setups = dao.setups().map { rows -> rows.map { it.body }.filter { !it.archived } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val tags = dao.tags().map { rows -> rows.map { it.body } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val recentSymbols = dao.trades().map { rows -> rows.map { it.instrumentId }.distinct().take(4) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val editing: Boolean get() = request.editId != null
    private var tradeId: String = request.editId ?: UuidV7.new()
    private var original: TradeDto? = null

    var accountId by mutableStateOf<String?>(null)
    var instrumentId by mutableStateOf<String?>(null)
    var direction by mutableStateOf(TradeMath.Direction.LONG)
    var entry by mutableStateOf("")
    var stop by mutableStateOf("")
    var target by mutableStateOf("")
    var setupId by mutableStateOf<String?>(null)
    var variantId by mutableStateOf<String?>(null)
    var sizing by mutableStateOf(Preview.Sizing.Pct)
    var sizeValue by mutableStateOf("")
    /** The user changed the size away from the setup's own risk (Change risk). */
    var sizeOverridden by mutableStateOf(false)
    val followed = mutableStateListOf<String>()
    var notes by mutableStateOf("")
    val tagIds = mutableStateListOf<String>()
    var openedDate by mutableStateOf<LocalDate?>(null)
    var openedTime by mutableStateOf("")
    var commission by mutableStateOf("")
    var swap by mutableStateOf("")
    val shots = mutableStateListOf<Shot>()

    var line by mutableStateOf<Preview.Line?>(null); private set
    var rateMissing by mutableStateOf(false); private set
    var saving by mutableStateOf(false); private set
    var error by mutableStateOf<SaveRefused.Reason?>(null); private set
    var ready by mutableStateOf(false); private set

    init {
        viewModelScope.launch {
            val source = (request.editId ?: request.copyOf)?.let { dao.tradeNow(it)?.body }
            if (source != null) fill(source, copy = request.copyOf != null)
            else {
                accountId = dao.meta(Meta.SELECTED_ACCOUNT)?.takeIf { dao.accountNow(it)?.archived == false }
                    ?: dao.accounts().first().firstOrNull { !it.archived }?.id
            }
            if (request.editId != null) {
                dao.screenshotsNow(request.editId).filter { !it.removed }.sortedBy { it.position }.forEach {
                    shots += Shot(it.id, it.localPath, it.remoteUrl, it.timeframeLabel, existing = it)
                }
            }
            if (openedDate == null) now()
            ready = true
        }
        viewModelScope.launch {
            snapshotFlow { listOf(accountId, instrumentId, direction, entry, stop, target, setupId, variantId, sizing, sizeValue, openedDate, openedTime) }
                .collectLatest { recompute() }
        }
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
        commission = t.commission.takeIf { BigDecimal(it).signum() != 0 } ?: ""
        swap = t.swapFunding.takeIf { BigDecimal(it).signum() != 0 } ?: ""
        if (!copy) {
            val at = Instant.parse(t.openedAt).atZone(zone)
            openedDate = at.toLocalDate()
            openedTime = at.toLocalTime().truncatedTo(ChronoUnit.MINUTES).toString()
        }
    }

    fun account(): AccountDto? = accounts.value.firstOrNull { it.id == accountId }
    fun instrument(): InstrumentDto? = instruments.value.firstOrNull { it.id == instrumentId }
    fun setup(): SetupDto? = setups.value.firstOrNull { it.id == setupId }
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

    private fun dec(s: String) = s.trim().replace(",", "").takeIf { it.isNotEmpty() }?.let { runCatching { BigDecimal(it) }.getOrNull() }

    /** The cached rate from the pair's quote currency to the account's, for when the trade opened. */
    suspend fun rate(): BigDecimal? {
        val acc = account() ?: return null
        val ins = instrument() ?: return null
        return c.journal.rate(ins.quoteCcy, acc.accountCurrency, openedAt() ?: Instant.now())
    }

    /** After the cached accounts or instruments arrive. */
    fun refreshLine() {
        viewModelScope.launch { recompute() }
    }

    private suspend fun recompute() {
        val acc = account()
        val ins = instrument()
        val e = dec(entry)
        val s = dec(stop)
        val v = dec(sizeValue)
        if (acc == null || ins == null || e == null || s == null || v == null) { line = null; rateMissing = false; return }
        val rate = c.journal.rate(ins.quoteCcy, acc.accountCurrency, openedAt() ?: Instant.now())
        rateMissing = rate == null
        line = rate?.let {
            Preview.line(
                equity = BigDecimal(acc.equity), sizing = sizing, value = v, direction = direction, entry = e, stop = s, target = dec(target),
                specs = Preview.Specs(BigDecimal(ins.contractSize), BigDecimal(ins.sizeStep), BigDecimal(ins.pipSize)), rate = it,
            )
        }
    }

    /** The risk line's sub: within the setup's limit, or over it. Null without a setup. */
    fun overLimit(): BigDecimal? {
        val l = limits() ?: return null
        val acc = account() ?: return null
        val risk = line?.riskAmount ?: return null
        val limit = Preview.limitMoney(BigDecimal(acc.equity), if (l.riskMode == LimitsDto.RiskMode.amount) TradeMath.RiskMode.AMOUNT else TradeMath.RiskMode.PCT, BigDecimal(l.riskValue))
        return if (risk > limit) limit else null
    }

    fun limitMoney(): BigDecimal? {
        val l = limits() ?: return null
        val acc = account() ?: return null
        return Preview.limitMoney(BigDecimal(acc.equity), if (l.riskMode == LimitsDto.RiskMode.amount) TradeMath.RiskMode.AMOUNT else TradeMath.RiskMode.PCT, BigDecimal(l.riskValue))
    }

    val canSave: Boolean get() = !saving && account() != null && instrument() != null && dec(entry) != null && dec(stop) != null && line != null && openedAt() != null

    fun addPicked(uris: List<Uri>) {
        viewModelScope.launch {
            c.screenshotFiles.import(uris).forEach { shots += Shot(it.id, it.path, null, null, draft = it) }
        }
    }

    fun label(shot: Shot, label: String?) {
        val i = shots.indexOfFirst { it.id == shot.id }
        if (i >= 0) shots[i] = shot.copy(label = label)
    }

    fun move(shot: Shot, by: Int) {
        val i = shots.indexOfFirst { it.id == shot.id }
        val j = (i + by).coerceIn(0, shots.lastIndex)
        if (i < 0 || i == j) return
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
        saving = true
        error = null
        viewModelScope.launch {
            val variant = variant()
            val put = PutTradeDto(
                accountId = acc.id,
                instrumentId = ins.id,
                direction = if (direction == TradeMath.Direction.SHORT) PutTradeDto.Direction.short else PutTradeDto.Direction.long,
                entryPrice = dec(entry)!!.toPlainString(),
                stopPrice = dec(stop)!!.toPlainString(),
                propertySize = l.size.toPlainString(),
                openedAt = opened.truncatedTo(ChronoUnit.MILLIS).toString(),
                exits = original?.exits.orEmpty().map { com.wisdomose.journalbuddy.api.models.TradeExitInput(it.id, it.price, it.propertySize, it.at) },
                clientUpdatedAt = c.journal.stamp(),
                setupId = setupId,
                variantId = variant?.id,
                targetPrice = dec(target)?.toPlainString(),
                riskMode = when (sizing) {
                    Preview.Sizing.Pct -> PutTradeDto.RiskMode.pct
                    Preview.Sizing.Amount -> PutTradeDto.RiskMode.amount
                    Preview.Sizing.Lots -> original?.riskMode?.let { m -> PutTradeDto.RiskMode.entries.firstOrNull { it.value == m.value } }
                },
                riskValue = if (sizing == Preview.Sizing.Lots) original?.riskValue else dec(sizeValue)!!.toPlainString(),
                commission = dec(commission)?.toPlainString(),
                swapFunding = dec(swap)?.toPlainString(),
                leverage = original?.leverage,
                notes = notes.trim().takeIf { it.isNotEmpty() },
                tagIds = tagIds.toList(),
                ruleChecks = if (setupId == null) emptyList() else variant?.effectiveRules.orEmpty().map {
                    RuleCheckInput(ruleKey(it.setupRuleId, it.variantRuleChangeId) in followed, it.setupRuleId, it.variantRuleChangeId)
                },
            )
            try {
                c.journal.saveTrade(tradeId, put, online.value)
                // Screenshots: removals, labels and order of the ones it had, then the new ones, last.
                val kept = shots.mapNotNull { it.existing?.let { e -> it to e } }
                dao.screenshotsNow(tradeId).filter { !it.removed && it.id !in kept.map { k -> k.second.id } }.forEach { c.journal.removeScreenshot(it) }
                kept.forEachIndexed { i, (shot, e) ->
                    if (shot.label != e.timeframeLabel) c.journal.labelScreenshot(dao.screenshotNow(e.id) ?: e, shot.label)
                    if (e.position != i) c.journal.moveScreenshot(dao.screenshotNow(e.id) ?: e, i)
                }
                val drafts = shots.mapNotNull { s -> s.draft?.copy(label = s.label) }
                if (drafts.isNotEmpty()) c.journal.addScreenshots(tradeId, drafts)
                onSaved()
            } catch (e: SaveRefused) {
                error = e.reason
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
        fun ruleKey(setupRuleId: String?, changeId: String?) = changeId ?: setupRuleId ?: ""
    }
}

fun TagDto.isMood() = kind == TagDto.Kind.mood
