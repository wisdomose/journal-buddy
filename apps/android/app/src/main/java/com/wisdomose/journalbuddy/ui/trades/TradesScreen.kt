package com.wisdomose.journalbuddy.ui.trades

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.Chip
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.ListPanel
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.RoundIconButton
import com.wisdomose.journalbuddy.ui.components.SearchBox
import com.wisdomose.journalbuddy.ui.components.TabHeader
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.main.LocalShell
import com.wisdomose.journalbuddy.ui.main.TradeRow
import com.wisdomose.journalbuddy.ui.theme.JbColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.math.BigDecimal
import java.time.LocalDate

/** The Trades list's filter (`Sheet — Filter trades`), applied to the trades on the phone so it works offline. */
data class TradeFilter(
    val result: Result = Result.All,
    val sessions: Set<TradeDto.Session> = emptySet(),
    val setupIds: Set<String> = emptySet(),
    val accountIds: Set<String> = emptySet(),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val query: String = "",
) {
    enum class Result { All, Wins, Losses, RuleBroken }

    fun matches(t: TradeEntity): Boolean {
        val b = t.body
        val r = when (result) {
            Result.All -> true
            Result.Wins -> b.result == TradeDto.Result.win
            Result.Losses -> b.result == TradeDto.Result.loss
            Result.RuleBroken -> t.ruleBroken
        }
        if (!r) return false
        if (sessions.isNotEmpty() && b.session !in sessions) return false
        if (setupIds.isNotEmpty() && b.setupId !in setupIds) return false
        if (accountIds.isNotEmpty() && b.accountId !in accountIds) return false
        val day = runCatching { LocalDate.parse(t.tradingDay) }.getOrNull()
        if (from != null && (day == null || day < from)) return false
        if (to != null && (day == null || day > to)) return false
        val q = query.trim()
        if (q.isNotEmpty() && listOfNotNull(b.symbol, b.setupName, b.notes).none { it.contains(q, ignoreCase = true) }) return false
        return true
    }

    val isEmpty get() = this == TradeFilter(query = query)
}

class TradesViewModel(c: AppContainer) : JournalViewModel(c) {
    val trades = dao.trades().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val setups = dao.setups().map { rows -> rows.map { it.body } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val accounts = dao.accounts().map { rows -> rows.map { it.body } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    var filter by mutableStateOf(TradeFilter())
}

/** `Mobile — Trades`: every trade on the phone, newest first, grouped by trading day. */
@Composable
fun TradesScreen() {
    val vm = containerViewModel { TradesViewModel(it) }
    val shell = LocalShell.current
    val all by vm.trades.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val sync by vm.sync.collectAsStateWithLifecycle()
    var searching by remember { mutableStateOf(false) }
    var filterSheet by remember { mutableStateOf(false) }
    val filter = vm.filter

    AppScreen(
        refreshing = sync.running && sync.firstSyncReceived == null,
        onRefresh = vm::refresh,
        header = {
            TabHeader(stringResource(R.string.tab_trades)) {
                RoundIconButton(JbIcons.search, stringResource(R.string.search), onClick = {
                    searching = !searching
                    if (!searching) vm.filter = filter.copy(query = "")
                })
                RoundIconButton(JbIcons.slidersHorizontal, stringResource(R.string.filter), onClick = { filterSheet = true })
            }
            if (searching) {
                Column(Modifier.padding(top = 6.dp)) { SearchBox(filter.query, { vm.filter = filter.copy(query = it) }, stringResource(R.string.search_trades)) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val quick = listOf(
                    TradeFilter.Result.All to stringResource(R.string.filter_all_count, all?.size ?: 0),
                    TradeFilter.Result.Wins to stringResource(R.string.filter_wins),
                    TradeFilter.Result.Losses to stringResource(R.string.filter_losses),
                    TradeFilter.Result.RuleBroken to stringResource(R.string.filter_rule_broken),
                )
                quick.forEach { (r, label) ->
                    Chip(label, selected = filter.result == r, onClick = { vm.filter = filter.copy(result = r) }, check = false)
                }
            }
        },
    ) {
        if (!online) item { OfflineNote(readOnly = false) }
        val list = all
        when {
            list == null -> item { LoadingNote() }
            list.isEmpty() && sync.firstSyncReceived != null -> item { LoadingNote() }
            list.isEmpty() -> item { EmptyNote(stringResource(R.string.trades_empty_title), stringResource(R.string.trades_empty_sub)) }
            else -> {
                val shown = list.filter(filter::matches)
                if (shown.isEmpty()) item { EmptyNote(stringResource(R.string.trades_none_match)) }
                tradeDays(shown) { shell.openTrade(it) }
            }
        }
    }

    if (filterSheet) {
        val setups by vm.setups.collectAsStateWithLifecycle()
        val accounts by vm.accounts.collectAsStateWithLifecycle()
        FilterSheet(
            initial = filter,
            setups = setups,
            accounts = accounts,
            count = { f -> all.orEmpty().count(f::matches) },
            onApply = { vm.filter = it; filterSheet = false },
            onDismiss = { filterSheet = false },
        )
    }
}

/** Day groups: "Fri 11 Dec" and the day's R, then the day's trades in one card. */
fun androidx.compose.foundation.lazy.LazyListScope.tradeDays(trades: List<TradeEntity>, open: (String) -> Unit) {
    val days = trades.groupBy { it.tradingDay }.toList()
    items(days, key = { it.first }) { (day, rows) ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(Format.day(day), style = text(12, FontWeight.Medium, JbColors.sub))
                val closed = rows.mapNotNull { Format.dec(it.body.realizedR) }
                if (closed.isNotEmpty()) {
                    val total = closed.fold(BigDecimal.ZERO, BigDecimal::add)
                    Text(Format.r(total), style = text(12, FontWeight.Medium, resultColor(total.signum())))
                }
            }
            ListPanel {
                rows.forEachIndexed { i, t -> TradeRow(t, first = i == 0) { open(t.id) } }
            }
        }
    }
}
