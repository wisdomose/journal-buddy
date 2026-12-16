package com.wisdomose.journalbuddy.ui.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.AmountsDto
import com.wisdomose.journalbuddy.api.models.DashboardDto
import com.wisdomose.journalbuddy.api.models.RecentTradeDto
import com.wisdomose.journalbuddy.api.models.SettingsDto
import com.wisdomose.journalbuddy.data.db.Meta
import com.wisdomose.journalbuddy.data.db.MetaEntity
import com.wisdomose.journalbuddy.data.journal.ActionResult
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.ErrorNote
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.Panel
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.StatCard
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.main.AccountPill
import com.wisdomose.journalbuddy.ui.main.AccountSheet
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.main.LocalShell
import com.wisdomose.journalbuddy.ui.theme.JbColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

class DashboardViewModel(c: AppContainer) : JournalViewModel(c) {
    val accounts = dao.accounts().map { rows -> rows.map { it.body } }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val selected = dao.metaFlow(Meta.SELECTED_ACCOUNT).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val unsynced = dao.unsyncedTradeCount().stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    var dashboard by mutableStateOf<DashboardDto?>(null); private set
    var loading by mutableStateOf(true); private set
    var failed by mutableStateOf(false); private set

    init {
        // A new answer when the account changes, and after each sync (which may have brought trades).
        viewModelScope.launch {
            combine(selected, sync.map { it.running }.distinctUntilChanged()) { account, running -> account to running }
                .collect { (account, running) -> if (!running) load(account) }
        }
    }

    private suspend fun load(account: String?) {
        c.online.cachedDashboard(account)?.let { dashboard = it }
        when (val r = c.online.dashboard(account)) {
            is ActionResult.Ok -> { dashboard = r.value; failed = false }
            ActionResult.Offline -> failed = false
            is ActionResult.Failed -> failed = dashboard == null
        }
        loading = false
    }

    fun select(accountId: String?) {
        viewModelScope.launch {
            if (accountId == null) dao.deleteMeta(Meta.SELECTED_ACCOUNT) else dao.putMeta(MetaEntity(Meta.SELECTED_ACCOUNT, accountId))
        }
    }

    fun retry() {
        loading = true
        viewModelScope.launch { load(selected.value) }
    }
}

/** `Mobile — Dashboard`: the week so far, from GET /dashboard (kept for offline). */
@Composable
fun DashboardScreen(onSeeAll: () -> Unit, onAccounts: () -> Unit) {
    val vm = containerViewModel { DashboardViewModel(it) }
    val shell = LocalShell.current
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val selectedId by vm.selected.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val sync by vm.sync.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var accountSheet by remember { mutableStateOf(false) }
    val selected = accounts?.firstOrNull { it.id == selectedId }

    AppScreen(
        refreshing = sync.running && sync.firstSyncReceived == null,
        onRefresh = vm::refresh,
        header = {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                AccountPill(selected?.name ?: stringResource(R.string.all_accounts), onClick = { accountSheet = true })
            }
        },
    ) {
        if (!online) item { OfflineNote(readOnly = false) }
        sync.firstSyncReceived?.let { n -> item { FirstSyncNote(n) } }
        val list = accounts
        when {
            list == null -> item { LoadingNote() }
            list.isEmpty() && sync.firstSyncReceived == null && !sync.running -> item {
                Panel(spacing = 12.dp) {
                    Text(stringResource(R.string.dash_no_account_title), style = text(15, FontWeight.Medium))
                    Text(stringResource(R.string.dash_no_account_sub), style = text(13, color = JbColors.sub))
                    PrimaryButton(stringResource(R.string.dash_add_account), onClick = onAccounts, enabled = online)
                }
            }
            vm.dashboard == null && vm.loading -> item { LoadingNote() }
            vm.dashboard == null && vm.failed -> item { ErrorNote(vm::retry) }
            vm.dashboard == null -> item { EmptyNote(stringResource(R.string.dash_offline_empty)) }
            else -> dashboard(vm.dashboard!!, settings, onSeeAll, shell.openTrade)
        }
    }

    if (accountSheet) {
        AccountSheet(
            accounts = accounts.orEmpty(),
            selectedId = selectedId,
            allowAll = true,
            onSelect = { vm.select(it); accountSheet = false },
            onDismiss = { accountSheet = false },
            onManage = { accountSheet = false; onAccounts() },
        )
    }
}

@Composable
private fun FirstSyncNote(received: Int) {
    Panel {
        Text(stringResource(R.string.first_sync_title), style = text(14, FontWeight.Medium))
        Text(pluralStringResource(R.plurals.first_sync_items, received, received), style = text(12, color = JbColors.dim))
    }
}

/** The headline number in the unit the user chose (Settings · Show results in). */
private fun AmountsDto.primary(unit: SettingsDto.DisplayUnit?, currency: String): Pair<String, Int?> = when (unit) {
    SettingsDto.DisplayUnit.money -> Format.money(money, currency, 0, signed = true) to Format.dec(money)?.signum()
    SettingsDto.DisplayUnit.pips -> (Format.dec(pips)?.let { (if (it.signum() > 0) "+" else "") + it.stripTrailingZeros().toPlainString().replace("-", Format.MINUS) } ?: "—") to Format.dec(pips)?.signum()
    else -> Format.r(r) to Format.dec(r)?.signum()
}

private fun androidx.compose.foundation.lazy.LazyListScope.dashboard(
    d: DashboardDto,
    settings: SettingsDto?,
    onSeeAll: () -> Unit,
    openTrade: (String) -> Unit,
) {
    val s = d.summary
    val currency = s.units.currency
    item {
        Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val from = d.period.from?.let(LocalDate::parse)
            val to = d.period.to?.let(LocalDate::parse)
            if (from != null && to != null) Text(stringResource(R.string.dash_week, d.period.isoWeek.toInt(), Format.range(from, to)), style = text(13, color = JbColors.sub))
            val (big, sign) = s.net.primary(settings?.displayUnit, currency)
            Text(big, style = text(44, FontWeight.Medium, resultColor(sign)), modifier = Modifier.testTag("dash-net"))
            Text(
                listOf(Format.money(s.net.money, currency, 0, signed = true), androidx.compose.ui.res.pluralStringResource(R.plurals.trades_count, s.trades.toInt(), s.trades.toInt())).joinToString(" · "),
                style = text(14),
            )
        }
    }
    item {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard(stringResource(R.string.stat_win_rate), s.winRate?.let { Format.pct(Format.dec(it)) } ?: "—", Modifier.weight(1f))
            StatCard(stringResource(R.string.stat_avg_r), Format.r(s.avgR), Modifier.weight(1f))
            StatCard(stringResource(R.string.stat_rules_broken), s.ruleBroken.toString(), Modifier.weight(1f), if (s.ruleBroken > 0) JbColors.loss else JbColors.text)
        }
    }
    if (d.equity.points.isNotEmpty()) item { EquityCard(d) }
    if (d.review.daysUnreviewed > 0 || d.review.tradesNeedingNotes > 0) item {
        Panel {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                LucideIcon(JbIcons.clipboardCheck, JbColors.text, 20.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(androidx.compose.ui.res.pluralStringResource(R.plurals.review_due, d.review.daysUnreviewed.toInt(), d.review.daysUnreviewed.toInt()), style = text(14, FontWeight.Medium))
                    if (d.review.tradesNeedingNotes > 0) Text(androidx.compose.ui.res.pluralStringResource(R.plurals.need_notes, d.review.tradesNeedingNotes.toInt(), d.review.tradesNeedingNotes.toInt()), style = text(12, color = JbColors.dim))
                }
            }
        }
    }
    item {
        Panel(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 12.dp), spacing = 0.dp) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.dash_recent), style = text(14, FontWeight.Medium))
                Text(stringResource(R.string.dash_see_all), style = text(12, color = JbColors.sub), modifier = Modifier.clickable(role = Role.Button, onClick = onSeeAll))
            }
            if (d.recentTrades.isEmpty()) Text(stringResource(R.string.dash_no_trades), style = text(13, color = JbColors.dim), modifier = Modifier.padding(vertical = 9.dp))
            d.recentTrades.forEach { RecentRow(it, currency) { openTrade(it.id) } }
        }
    }
}

@Composable
private fun RecentRow(t: RecentTradeDto, currency: String, onClick: () -> Unit) {
    Divider()
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text("${t.symbol} ${stringResource(if (t.direction == RecentTradeDto.Direction.short) R.string.direction_short else R.string.direction_long)}", style = text(14, FontWeight.Medium))
            val session = when (t.session) {
                RecentTradeDto.Session.asia -> stringResource(R.string.session_asia)
                RecentTradeDto.Session.london -> stringResource(R.string.session_london)
                RecentTradeDto.Session.new_york -> stringResource(R.string.session_new_york)
                RecentTradeDto.Session.overlap -> stringResource(R.string.session_overlap)
                else -> null
            }
            Text(listOfNotNull(session, t.setupName ?: stringResource(R.string.no_setup)).joinToString(" · "), style = text(12, color = JbColors.dim))
        }
        if (t.status == RecentTradeDto.Status.open) Text(stringResource(R.string.trade_open), style = text(14, FontWeight.Medium, JbColors.sub))
        else Text(Format.r(t.amounts.r), style = text(14, FontWeight.Medium, resultColor(Format.dec(t.amounts.r)?.signum())))
    }
}

/** Equity curve: the running R (black line over a light area) and, grey, what following every rule would have made. */
@Composable
private fun EquityCard(d: DashboardDto) {
    val points = d.equity.points
    Panel {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.dash_equity), style = text(14, FontWeight.Medium))
            val from = LocalDate.parse(d.equity.from)
            val to = LocalDate.parse(d.equity.to)
            Text(Format.range(from, to), style = text(12, color = JbColors.dim))
        }
        val total = points.map { Format.dec(it.total.r)?.toFloat() ?: 0f }
        val rules = points.map { Format.dec(it.rulesFollowed.r)?.toFloat() ?: 0f }
        Canvas(Modifier.fillMaxWidth().height(96.dp)) {
            val series = listOf(0f) + total
            val ruled = listOf(0f) + rules
            val lo = (series + ruled).min()
            val hi = (series + ruled).max()
            val span = (hi - lo).takeIf { it > 0f } ?: 1f
            fun x(i: Int) = if (series.size == 1) 0f else size.width * i / (series.size - 1)
            fun y(v: Float) = size.height - 2f - (v - lo) / span * (size.height - 4f)
            val line = Path().apply { series.forEachIndexed { i, v -> if (i == 0) moveTo(x(i), y(v)) else lineTo(x(i), y(v)) } }
            val area = Path().apply { addPath(line); lineTo(x(series.lastIndex), size.height); lineTo(0f, size.height); close() }
            drawPath(area, Color(0x0A000000))
            val grey = Path().apply { ruled.forEachIndexed { i, v -> if (i == 0) moveTo(x(i), y(v)) else lineTo(x(i), y(v)) } }
            drawPath(grey, Color(0xFFA8A8A8), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(line, JbColors.black, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (series.size == 1) drawCircle(JbColors.black, 2.dp.toPx(), Offset(0f, y(series[0])))
        }
        Text(stringResource(R.string.dash_if_rules, Format.r(d.equity.ifRulesFollowed.r)), style = text(12, color = JbColors.sub))
    }
}
