package com.wisdomose.journalbuddy.ui.more

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.TradeFilterDto
import com.wisdomose.journalbuddy.api.models.TradePageDto
import com.wisdomose.journalbuddy.data.journal.ActionResult
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.BackHeader
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.ErrorNote
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.ListPanel
import com.wisdomose.journalbuddy.ui.components.ListRow
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.SectionLabel
import com.wisdomose.journalbuddy.ui.components.TabHeader
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.main.LocalShell
import com.wisdomose.journalbuddy.ui.main.directionLabel
import com.wisdomose.journalbuddy.ui.main.resultSign
import com.wisdomose.journalbuddy.ui.main.sessionLabel
import com.wisdomose.journalbuddy.ui.theme.JbColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MoreViewModel(c: AppContainer) : JournalViewModel(c) {
    val folders = dao.folders().map { rows -> rows.map { it.body } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val accounts = dao.accounts().map { it.size }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)
}

/** `Mobile — More`: only what exists in the app so far (analytics, accounts, settings, saved folders). */
@Composable
fun MoreScreen(onAccounts: () -> Unit, onSettings: () -> Unit, onFolder: (String) -> Unit, onAnalytics: () -> Unit) {
    val vm = containerViewModel { MoreViewModel(it) }
    val folders by vm.folders.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    AppScreen(header = { TabHeader(stringResource(R.string.tab_more)) }) {
        item {
            ListPanel {
                ListRow(stringResource(R.string.more_analytics), first = true, icon = JbIcons.chartNoAxesColumn, titleSize = 15, onClick = onAnalytics)
            }
        }
        if (folders.isNotEmpty()) {
            item { SectionLabel(stringResource(R.string.more_folders)) }
            item {
                ListPanel {
                    folders.forEachIndexed { i, f ->
                        ListRow(f.name, first = i == 0, icon = JbIcons.folder, value = f.trades.toString(), titleSize = 15, onClick = { onFolder(f.id) })
                    }
                }
            }
        }
        item {
            ListPanel {
                ListRow(stringResource(R.string.more_accounts), first = true, icon = JbIcons.wallet, value = accounts.takeIf { it > 0 }?.toString(), titleSize = 15, onClick = onAccounts)
                ListRow(stringResource(R.string.more_settings), first = false, icon = JbIcons.settings2, titleSize = 15, onClick = onSettings)
            }
        }
    }
}

class FolderViewModel(c: AppContainer, private val id: String) : JournalViewModel(c) {
    val folder = dao.folder(id).map { it?.body }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    var page by mutableStateOf<TradePageDto?>(null); private set
    var loading by mutableStateOf(true); private set
    var failed by mutableStateOf(false); private set
    val trades = dao.trades().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch { sync.map { it.running }.distinctUntilChanged().collect { if (!it) load() } }
    }

    fun load() {
        viewModelScope.launch {
            loading = true
            c.online.cachedFolderTrades(id)?.let { page = it }
            when (val r = c.online.folderTrades(id)) {
                is ActionResult.Ok -> { page = r.value; failed = false }
                ActionResult.Offline -> failed = false
                is ActionResult.Failed -> failed = page == null
            }
            loading = false
        }
    }
}

/** `Mobile — Folder`: a saved filter's trades and their summary, as the server applies the filter. */
@Composable
fun FolderScreen(id: String, onBack: () -> Unit) {
    val vm = containerViewModel(key = "folder-$id") { FolderViewModel(it, id) }
    val shell = LocalShell.current
    val folder by vm.folder.collectAsStateWithLifecycle()
    val local by vm.trades.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    AppScreen(header = { BackHeader(folder?.name ?: "", onBack) }, onRefresh = vm::refresh) {
        if (!online) item { OfflineNote(readOnly = true) }
        folder?.filter?.let { f -> item { FilterChips(f) } }
        val page = vm.page
        when {
            page == null && vm.loading -> item { LoadingNote() }
            page == null && vm.failed -> item { ErrorNote(vm::load) }
            page == null -> item { EmptyNote(stringResource(R.string.folder_offline_empty)) }
            else -> {
                val s = page.summary
                item {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(JbColors.app, RoundedCornerShape(14.dp)).border(1.dp, JbColors.border, RoundedCornerShape(14.dp))) {
                        FolderStat(stringResource(R.string.stat_trades), s.trades.toString(), Modifier.weight(1f), JbColors.text, true)
                        FolderStat(stringResource(R.string.stat_win), s.winRate?.let { Format.pct(Format.dec(it)) } ?: "—", Modifier.weight(1f), JbColors.text, true)
                        FolderStat(stringResource(R.string.stat_avg_r), Format.r(s.avgR), Modifier.weight(1f), resultColor(Format.dec(s.avgR)?.signum()), true)
                        FolderStat(stringResource(R.string.stat_net), Format.r(s.netR), Modifier.weight(1f), resultColor(Format.dec(s.netR)?.signum()), false)
                    }
                }
                if (page.items.isEmpty()) item { EmptyNote(stringResource(R.string.trades_none_match)) }
                else item {
                    val byId = local.associateBy { it.id }
                    ListPanel {
                        page.items.forEachIndexed { i, t ->
                            // The phone's copy when it has one: it may be newer than the folder's last answer.
                            val trade = byId[t.id]?.body ?: t
                            if (i > 0) Divider()
                            Row(
                                Modifier.fillMaxWidth().clickable(role = Role.Button) { shell.openTrade(t.id) }.padding(vertical = 11.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("${trade.symbol} ${directionLabel(trade.direction)}", style = text(14, FontWeight.Medium))
                                    Text(listOfNotNull(Format.monthDay(trade.tradingDay), trade.setupName, trade.variantKey).joinToString(" · "), style = text(12, color = JbColors.sub))
                                }
                                if (trade.status == TradeDto.Status.open) Text(stringResource(R.string.trade_open), style = text(14, FontWeight.Medium, JbColors.sub))
                                else Text(Format.r(trade.realizedR), style = text(14, FontWeight.Medium, resultColor(trade.resultSign())))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderStat(label: String, value: String, modifier: Modifier, color: Color, divider: Boolean) {
    Row(modifier) {
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = text(11, color = JbColors.sub))
            Text(value, style = text(16, FontWeight.Medium, color))
        }
        if (divider) Box(Modifier.width(1.dp).fillMaxHeight().background(JbColors.border))
    }
}

/** The folder's saved filter in words: "Session: London", "Last 90 days". */
@Composable
private fun FilterChips(f: TradeFilterDto) {
    val chips = buildList {
        f.sessions?.takeIf { it.isNotEmpty() }?.let { s ->
            add(stringResource(R.string.folder_sessions, s.mapNotNull { sessionLabel(TradeDto.Session.entries.firstOrNull { e -> e.value == it.value }) }.joinToString(", ")))
        }
        f.result?.let { add(stringResource(when (it) { TradeFilterDto.Result.win -> R.string.filter_wins; TradeFilterDto.Result.loss -> R.string.filter_losses; else -> R.string.filter_breakeven })) }
        if (f.ruleBroken == true) add(stringResource(R.string.filter_rule_broken))
        if (f.accountIds.isNullOrEmpty()) add(stringResource(R.string.all_accounts))
        f.lastDays?.let { add(pluralStringResource(R.plurals.last_days, it.toInt(), it.toInt())) }
    }
    if (chips.isEmpty()) return
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        chips.forEach {
            Text(it, style = text(12), modifier = Modifier.border(1.dp, JbColors.border, RoundedCornerShape(99.dp)).padding(horizontal = 10.dp, vertical = 5.dp))
        }
    }
}
