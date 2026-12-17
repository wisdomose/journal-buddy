package com.wisdomose.journalbuddy.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import com.wisdomose.journalbuddy.api.models.CalendarDayDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.main.LocalShell
import com.wisdomose.journalbuddy.ui.main.directionLabel
import com.wisdomose.journalbuddy.ui.main.resultSign
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.CalendarDto
import com.wisdomose.journalbuddy.data.journal.ActionResult
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.ErrorNote
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.Panel
import com.wisdomose.journalbuddy.ui.components.RoundIconButton
import com.wisdomose.journalbuddy.ui.components.StatCard
import com.wisdomose.journalbuddy.ui.components.TabHeader
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.trades.Weekdays
import com.wisdomose.journalbuddy.ui.trades.monthWeeks
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/**
 * Tapping a day in the month (`Mobile — Calendar`): the first tap selects it and shows its trades under the
 * month; tapping the selected day again opens its review, as the frame's prototype link does.
 */
object CalendarTap {
    enum class Action { Select, OpenReview }

    fun on(selected: LocalDate?, tapped: LocalDate): Action = if (tapped == selected) Action.OpenReview else Action.Select

    /** The day selected when a month is shown: today in today's month, else none. */
    fun initial(month: YearMonth, today: LocalDate): LocalDate? = today.takeIf { YearMonth.from(it) == month }
}

class CalendarViewModel(c: AppContainer) : JournalViewModel(c) {
    var month by mutableStateOf(YearMonth.now(zone)); private set
    private val selection = MutableStateFlow(CalendarTap.initial(month, LocalDate.now(zone)))
    val selected: StateFlow<LocalDate?> = selection

    /** The selected day's trades on this phone, in the order they were opened. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedTrades = selection.flatMapLatest { d -> d?.let { dao.tradesOn(it.toString()) } ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    var data by mutableStateOf<CalendarDto?>(null); private set
    var loading by mutableStateOf(true); private set
    var failed by mutableStateOf(false); private set
    private var job: Job? = null

    init {
        viewModelScope.launch { sync.map { it.running }.distinctUntilChanged().collect { if (!it) load() } }
    }

    fun go(delta: Long) {
        month = month.plusMonths(delta)
        selection.value = CalendarTap.initial(month, LocalDate.now(zone))
        data = null
        load()
    }

    /** Returns true when the tap opens the day's review. */
    fun tap(date: LocalDate): Boolean = when (CalendarTap.on(selection.value, date)) {
        CalendarTap.Action.OpenReview -> true
        CalendarTap.Action.Select -> { selection.value = date; false }
    }

    fun load() {
        job?.cancel()
        val m = month.toString()
        loading = true
        job = viewModelScope.launch {
            c.online.cachedCalendar(m)?.let { data = it }
            when (val r = c.online.calendar(m)) {
                is ActionResult.Ok -> { data = r.value; failed = false }
                ActionResult.Offline -> failed = false
                is ActionResult.Failed -> failed = data == null
            }
            loading = false
        }
    }
}

/**
 * `Mobile — Calendar`: a month of trading days from GET /calendar (kept per month for offline), and the
 * selected day's trades from the phone. [onReview] opens a day's review.
 */
@Composable
fun CalendarScreen(onReview: (LocalDate) -> Unit) {
    val vm = containerViewModel { CalendarViewModel(it) }
    val online by vm.online.collectAsStateWithLifecycle()
    val sync by vm.sync.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val selectedTrades by vm.selectedTrades.collectAsStateWithLifecycle()
    val shell = LocalShell.current
    AppScreen(
        refreshing = sync.running && sync.firstSyncReceived == null,
        onRefresh = vm::refresh,
        header = {
            TabHeader(Format.month(vm.month.atDay(1)) + if (vm.month.year != YearMonth.now().year) " ${vm.month.year}" else "") {
                RoundIconButton(JbIcons.chevronLeft, stringResource(R.string.previous_month), { vm.go(-1) }, size = 36.dp)
                RoundIconButton(JbIcons.chevronRight, stringResource(R.string.next_month), { vm.go(1) }, size = 36.dp)
            }
        },
    ) {
        if (!online) item { OfflineNote(readOnly = true) }
        val d = vm.data
        when {
            d == null && vm.loading -> item { LoadingNote() }
            d == null && vm.failed -> item { ErrorNote(vm::load) }
            d == null -> item { EmptyNote(stringResource(R.string.calendar_offline_empty)) }
            else -> {
                item {
                    val t = d.totals
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatCard(stringResource(R.string.calendar_net), Format.r(t.net.r), Modifier.weight(1f), resultColor(Format.dec(t.net.r)?.signum()), size = 17)
                        StatCard(stringResource(R.string.calendar_green_days), stringResource(R.string.x_of_y, t.greenDays.toInt(), t.tradingDays.toInt()), Modifier.weight(1f), size = 17)
                        StatCard(stringResource(R.string.calendar_reviews), stringResource(R.string.x_of_y, t.reviewedDays.toInt(), t.tradingDays.toInt()), Modifier.weight(1f), size = 17)
                    }
                }
                item { MonthGrid(vm.month, d, selected) { if (vm.tap(it)) onReview(it) } }
                selected?.let { day ->
                    item { SelectedDay(day, d.days.firstOrNull { it.date == day.toString() }, selectedTrades, { onReview(day) }, shell.openTrade) }
                }
            }
        }
    }
}

@Composable
private fun MonthGrid(month: YearMonth, d: CalendarDto, selected: LocalDate?, onTap: (LocalDate) -> Unit) {
    val byDate = d.days.associateBy { it.date }
    val today = runCatching { LocalDate.parse(d.today) }.getOrDefault(LocalDate.now())
    Panel(padding = androidx.compose.foundation.layout.PaddingValues(10.dp), spacing = 4.dp) {
        Weekdays(11)
        monthWeeks(month).forEach { week ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                week.forEach { date ->
                    val day = date?.let { byDate[it.toString()] }
                    val traded = day != null && day.trades > 0
                    val shape = RoundedCornerShape(8.dp)
                    val isSelected = date != null && date == selected
                    // Selected: black with white text. Today: a black outline. A day with trades: tint.
                    val fill = when {
                        isSelected -> JbColors.black
                        traded -> JbColors.tint
                        else -> Color.Transparent
                    }
                    Box(
                        Modifier.weight(1f).height(50.dp).background(fill, shape)
                            .border(1.dp, if (date == today && !isSelected) JbColors.black else Color.Transparent, shape)
                            .then(if (date != null) Modifier.clickable(role = Role.Button) { onTap(date) }.testTag("day-$date") else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (date != null) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            val bold = isSelected || date == today
                            Text(date.dayOfMonth.toString(), style = text(13, if (bold) FontWeight.SemiBold else FontWeight.Normal, if (isSelected) JbColors.onBlack else JbColors.text))
                            if (traded && day!!.closed > 0) {
                                val color = if (isSelected) JbColors.onBlack else resultColor(dayResultSign(day))
                                Text(Format.r(day.net.r).removeSuffix("R"), style = text(10, FontWeight.Medium, color))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The day's colour as the server judged it (PLAN.md §7: by R, or by money when a trade has no R). */
private fun dayResultSign(day: CalendarDayDto): Int? = when (day.result) {
    CalendarDayDto.Result.win -> 1
    CalendarDayDto.Result.loss -> -1
    CalendarDayDto.Result.breakeven -> 0
    else -> null
}

/**
 * `Selected day`: "Thu 10 Dec · 2 trades" and the day's net, then a line per trade ("BTCUSDT Short · Range
 * fade", its R). The head opens the day's review; a trade opens its detail.
 */
@Composable
private fun SelectedDay(date: LocalDate, day: CalendarDayDto?, trades: List<TradeEntity>, onReview: () -> Unit, onTrade: (String) -> Unit) {
    Panel(padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp), spacing = 8.dp) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onReview).testTag("selected-day"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val head = if (trades.isEmpty()) Format.day(date) else "${Format.day(date)} · ${pluralStringResource(R.plurals.trades_count, trades.size, trades.size)}"
            Text(head, style = text(14, FontWeight.Medium), modifier = Modifier.weight(1f))
            if (day != null && day.closed > 0) Text(Format.r(day.net.r), style = text(14, FontWeight.Medium, resultColor(dayResultSign(day))))
            LucideIcon(JbIcons.chevronRight, JbColors.dim, 15.dp, stringResource(R.string.calendar_open_review))
        }
        trades.forEach { e ->
            val t = e.body
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onTrade(t.id) }) {
                Divider()
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(listOfNotNull("${t.symbol} ${directionLabel(t.direction)}", t.setupName).joinToString(" · "), style = text(13), modifier = Modifier.weight(1f))
                    if (t.status == TradeDto.Status.open) Text(stringResource(R.string.trade_open), style = text(13, FontWeight.Medium, JbColors.sub))
                    else Text(Format.r(t.realizedR), style = text(13, FontWeight.Medium, resultColor(t.resultSign())))
                }
            }
        }
    }
}
