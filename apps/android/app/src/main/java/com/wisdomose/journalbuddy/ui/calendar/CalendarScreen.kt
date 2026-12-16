package com.wisdomose.journalbuddy.ui.calendar

import androidx.compose.foundation.background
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

class CalendarViewModel(c: AppContainer) : JournalViewModel(c) {
    var month by mutableStateOf(YearMonth.now()); private set
    var data by mutableStateOf<CalendarDto?>(null); private set
    var loading by mutableStateOf(true); private set
    var failed by mutableStateOf(false); private set
    private var job: Job? = null

    init {
        viewModelScope.launch { sync.map { it.running }.distinctUntilChanged().collect { if (!it) load() } }
    }

    fun go(delta: Long) {
        month = month.plusMonths(delta)
        data = null
        load()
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

/** `Mobile — Calendar`: a month of trading days from GET /calendar (kept per month for offline). */
@Composable
fun CalendarScreen() {
    val vm = containerViewModel { CalendarViewModel(it) }
    val online by vm.online.collectAsStateWithLifecycle()
    val sync by vm.sync.collectAsStateWithLifecycle()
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
                item { MonthGrid(vm.month, d) }
            }
        }
    }
}

@Composable
private fun MonthGrid(month: YearMonth, d: CalendarDto) {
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
                    Box(
                        Modifier.weight(1f).height(50.dp).background(if (traded) JbColors.tint else Color.Transparent, shape)
                            .border(1.dp, if (date == today) JbColors.black else Color.Transparent, shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (date != null) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(date.dayOfMonth.toString(), style = text(13, if (date == today) FontWeight.SemiBold else FontWeight.Normal))
                            if (traded && day!!.closed > 0) {
                                val r = Format.dec(day.net.r)
                                Text(Format.r(r).removeSuffix("R"), style = text(10, FontWeight.Medium, resultColor(r?.signum())))
                            }
                        }
                    }
                }
            }
        }
    }
}
