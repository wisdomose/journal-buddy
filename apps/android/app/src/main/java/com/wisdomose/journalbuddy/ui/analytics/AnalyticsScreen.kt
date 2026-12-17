package com.wisdomose.journalbuddy.ui.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.BreakdownDto
import com.wisdomose.journalbuddy.api.models.DistributionDto
import com.wisdomose.journalbuddy.api.models.MistakesDto
import com.wisdomose.journalbuddy.api.models.RuleBreakCostDto
import com.wisdomose.journalbuddy.api.models.SummaryDto
import com.wisdomose.journalbuddy.data.journal.ActionResult
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.BackHeader
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.EquityCurve
import com.wisdomose.journalbuddy.ui.components.ErrorNote
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.Panel
import com.wisdomose.journalbuddy.ui.components.RoundIconButton
import com.wisdomose.journalbuddy.ui.components.Segmented
import com.wisdomose.journalbuddy.ui.components.StatCard
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.main.JournalViewModel
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.trades.DateRangeSheet
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

class AnalyticsViewModel(c: AppContainer) : JournalViewModel(c) {
    var range by mutableStateOf(AnalyticsRange.Default); private set
    var group by mutableStateOf(AnalyticsGroup.Session); private set

    var summary by mutableStateOf<SummaryDto?>(null); private set
    var breakdown by mutableStateOf<BreakdownDto?>(null); private set
    var distribution by mutableStateOf<DistributionDto?>(null); private set
    var mistakes by mutableStateOf<MistakesDto?>(null); private set
    var loading by mutableStateOf(true); private set
    var failed by mutableStateOf(false); private set
    private var job: Job? = null
    private var breakdownJob: Job? = null

    /** The user's trading day, which presets count back from. */
    fun today(): LocalDate = LocalDate.now(zone)

    init {
        // Again after each sync, which may have brought trades.
        viewModelScope.launch { sync.map { it.running }.distinctUntilChanged().collect { if (!it) load() } }
    }

    fun pickRange(from: LocalDate?, to: LocalDate?) {
        val picked = AnalyticsRange.picked(from, to, today())
        if (picked == range) return
        range = picked
        summary = null; breakdown = null; distribution = null; mistakes = null
        load()
    }

    fun pickGroup(g: AnalyticsGroup) {
        if (g == group) return
        group = g
        breakdown = null
        breakdownJob?.cancel()
        breakdownJob = viewModelScope.launch { loadBreakdown(range, g) }
    }

    /** Shows what was last seen for this period, then asks the server for all four answers at once. */
    fun load() {
        job?.cancel()
        breakdownJob?.cancel()
        val r = range
        val g = group
        job = viewModelScope.launch {
            loading = true
            val online = c.online
            online.cachedAnalyticsSummary(r.key)?.let { summary = it }
            online.cachedAnalyticsDistribution(r.key)?.let { distribution = it }
            online.cachedAnalyticsMistakes(r.key)?.let { mistakes = it }
            val (from, to) = r.days(today()).let { (f, t) -> f?.toString() to t?.toString() }
            val s = async { online.analyticsSummary(r.key, from, to) }
            val b = async { loadBreakdown(r, g) }
            val d = async { online.analyticsDistribution(r.key, from, to) }
            val m = async { online.analyticsMistakes(r.key, from, to) }
            (d.await() as? ActionResult.Ok)?.let { distribution = it.value }
            (m.await() as? ActionResult.Ok)?.let { mistakes = it.value }
            when (val result = s.await()) {
                is ActionResult.Ok -> { summary = result.value; failed = false }
                ActionResult.Offline -> failed = false
                is ActionResult.Failed -> failed = summary == null
            }
            b.await()
            loading = false
        }
    }

    private suspend fun loadBreakdown(r: AnalyticsRange, g: AnalyticsGroup) {
        c.online.cachedAnalyticsBreakdown(g.by, r.key)?.let { if (group == g && range == r) breakdown = it }
        val (from, to) = r.days(today())
        val result = c.online.analyticsBreakdown(g.by, r.key, from?.toString(), to?.toString())
        if (result is ActionResult.Ok && group == g && range == r) breakdown = result.value
    }

    fun retry() = load()
}

/** `Mobile — Analytics`: the period's results, a breakdown, the spread of R and what mistakes cost. */
@Composable
fun AnalyticsScreen(onBack: () -> Unit) {
    val vm = containerViewModel { AnalyticsViewModel(it) }
    val online by vm.online.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var rangeSheet by remember { mutableStateOf(false) }
    val summary = vm.summary
    val unit = settings?.let { ResultUnit.of(it.displayUnit) } ?: ResultUnit.of(summary?.units?.displayUnit)
    val period = periodLabel(vm.range)

    AppScreen(
        onRefresh = vm::refresh,
        header = {
            BackHeader(stringResource(R.string.more_analytics), onBack, action = {
                RoundIconButton(JbIcons.calendar, stringResource(R.string.analytics_period), onClick = { rangeSheet = true }, size = 36.dp)
            })
        },
    ) {
        if (!online) item { OfflineNote(readOnly = true) }
        when {
            summary == null && vm.loading -> item { LoadingNote() }
            summary == null && vm.failed -> item { ErrorNote(vm::retry) }
            summary == null -> item { EmptyNote(stringResource(R.string.analytics_offline_empty)) }
            else -> analytics(vm, summary, unit, period)
        }
    }

    if (rangeSheet) {
        val today = vm.today()
        val (from, to) = vm.range.days(today)
        DateRangeSheet(
            from, to,
            onApply = { f, t -> vm.pickRange(f, t); rangeSheet = false },
            onDismiss = { rangeSheet = false },
            today = today,
        )
    }
}

@Composable
private fun periodLabel(range: AnalyticsRange): String {
    range.preset?.let { return stringResource(it.label) }
    val from = range.from
    val to = range.to
    return when {
        from != null && to != null -> "${Format.date(from)} – ${Format.date(to)}"
        from != null -> stringResource(R.string.range_since, Format.date(from))
        to != null -> stringResource(R.string.range_until, Format.date(to))
        else -> stringResource(R.string.range_all_time)
    }
}

@Composable
private fun amount(value: BigDecimal?, unit: ResultUnit, currency: String): String {
    val n = formatAmount(value, unit, currency)
    return if (unit == ResultUnit.Pips && value != null) stringResource(R.string.analytics_pips, n) else n
}

private fun LazyListScope.analytics(vm: AnalyticsViewModel, s: SummaryDto, unit: ResultUnit, period: String) {
    val currency = s.units.currency
    item {
        Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(period, style = text(13, color = JbColors.sub))
            val net = s.net.of(unit)
            Text(amount(net, unit, currency), style = text(40, FontWeight.Medium, resultColor(net?.signum())), modifier = Modifier.testTag("analytics-net"))
            Text(pluralStringResource(R.plurals.trades_count, s.trades.toInt(), s.trades.toInt()), style = text(14))
        }
    }
    item {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard(stringResource(R.string.stat_win_rate), s.winRate?.let { Format.pct(Format.dec(it)) } ?: "—", Modifier.weight(1f))
            StatCard(stringResource(R.string.stat_avg_r), Format.r(s.avgR), Modifier.weight(1f), resultColor(Format.dec(s.avgR)?.signum()))
            StatCard(stringResource(R.string.stat_rules_broken), s.ruleBroken.toString(), Modifier.weight(1f), if (s.ruleBroken > 0) JbColors.loss else JbColors.text)
        }
    }
    if (s.equityCurve.isNotEmpty()) item {
        Panel {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.dash_equity), style = text(14, FontWeight.Medium))
                Text(period, style = text(12, color = JbColors.dim))
            }
            EquityCurve(
                total = s.equityCurve.map { it.total.of(unit)?.toFloat() ?: 0f },
                rulesFollowed = s.equityCurve.map { it.rulesFollowed.of(unit)?.toFloat() ?: 0f },
            )
            Text(stringResource(R.string.dash_if_rules, amount(s.ifRulesFollowed.of(unit), unit, currency)), style = text(12, color = JbColors.sub))
        }
    }
    item {
        Segmented(
            listOf(
                AnalyticsGroup.Session to stringResource(R.string.analytics_by_session),
                AnalyticsGroup.Setup to stringResource(R.string.analytics_by_setup),
                AnalyticsGroup.Pair to stringResource(R.string.analytics_by_pair),
                AnalyticsGroup.Weekday to stringResource(R.string.analytics_by_weekday),
            ),
            vm.group, vm::pickGroup,
            segmentPadding = 7.dp,
        )
    }
    item { BreakdownCard(vm.group, vm.breakdown, unit, currency, period) }
    vm.distribution?.let { d -> if (d.trades > 0) item { DistributionCard(d) } }
    vm.mistakes?.let { m -> item { MistakesCard(m, unit) } }
}

@Composable
private fun CardHead(title: String, meta: String? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = text(14, FontWeight.Medium), modifier = Modifier.weight(1f, fill = false))
        if (meta != null) Text(meta, style = text(12, color = JbColors.dim))
    }
}

@Composable
private fun groupTitle(group: AnalyticsGroup, unit: ResultUnit): String = stringResource(
    if (unit == ResultUnit.R) when (group) {
        AnalyticsGroup.Session -> R.string.analytics_avg_by_session
        AnalyticsGroup.Setup -> R.string.analytics_avg_by_setup
        AnalyticsGroup.Pair -> R.string.analytics_avg_by_pair
        AnalyticsGroup.Weekday -> R.string.analytics_avg_by_weekday
    } else when (group) {
        AnalyticsGroup.Session -> R.string.analytics_net_by_session
        AnalyticsGroup.Setup -> R.string.analytics_net_by_setup
        AnalyticsGroup.Pair -> R.string.analytics_net_by_pair
        AnalyticsGroup.Weekday -> R.string.analytics_net_by_weekday
    },
)

@Composable
private fun groupName(group: AnalyticsGroup, bar: BreakdownBar): String = when (group) {
    AnalyticsGroup.Session -> when (bar.key) {
        "asia" -> stringResource(R.string.session_asia)
        "london" -> stringResource(R.string.session_london)
        "overlap" -> stringResource(R.string.session_overlap)
        "new_york" -> stringResource(R.string.session_new_york)
        else -> stringResource(R.string.analytics_no_session)
    }
    AnalyticsGroup.Weekday -> bar.key.toIntOrNull()?.takeIf { it in 1..7 }?.let { DayOfWeek.of(it).getDisplayName(TextStyle.FULL, Locale.UK) } ?: bar.key
    else -> bar.name ?: bar.key
}

/** `By session`: a bar per group, black above zero and red below, sized against the largest. */
@Composable
private fun BreakdownCard(group: AnalyticsGroup, b: BreakdownDto?, unit: ResultUnit, currency: String, period: String) {
    Panel(spacing = 12.dp) {
        CardHead(groupTitle(group, unit), period)
        if (b == null) {
            Text("—", style = text(13, color = JbColors.dim))
            return@Panel
        }
        val bars = breakdownBars(b.groups, unit)
        if (bars.isEmpty()) Text(stringResource(R.string.analytics_no_trades), style = text(13, color = JbColors.dim))
        bars.forEach { bar ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${groupName(group, bar)} · ${pluralStringResource(R.plurals.trades_count, bar.trades.toInt(), bar.trades.toInt())}",
                        style = text(13, color = JbColors.sub), modifier = Modifier.weight(1f), maxLines = 1,
                    )
                    Text(amount(bar.value, unit, currency), style = text(13, FontWeight.Medium, resultColor(bar.value?.signum())))
                }
                Box(Modifier.fillMaxWidth().height(8.dp).background(JbColors.tint, RoundedCornerShape(4.dp))) {
                    if (bar.fraction > 0f) {
                        val fill = if ((bar.value?.signum() ?: 0) < 0) JbColors.loss else JbColors.black
                        Box(Modifier.fillMaxWidth(bar.fraction).fillMaxHeight().background(fill, RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
    }
}

/** `Distribution`: closed trades per 1R bin; losses red, breakeven grey, wins black. */
@Composable
private fun DistributionCard(d: DistributionDto) {
    val columns = histogram(d)
    Panel(spacing = 12.dp) {
        CardHead(stringResource(R.string.analytics_results_in_r), pluralStringResource(R.plurals.trades_count, d.trades.toInt(), d.trades.toInt()))
        Row(Modifier.fillMaxWidth().height(90.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
            columns.forEach { col ->
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                    if (col.trades > 0) {
                        val color: Color = when {
                            col.sign < 0 -> JbColors.loss
                            col.sign == 0 -> JbColors.lineGrey
                            else -> JbColors.black
                        }
                        Box(Modifier.fillMaxWidth().fillMaxHeight(col.fraction.coerceAtLeast(0.04f)).background(color, RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
        val every = labelEvery(columns.size)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            columns.forEachIndexed { i, col ->
                Text(
                    if (i % every == 0) binLabel(col.lower) else "",
                    style = text(11, color = JbColors.dim), textAlign = TextAlign.Center, maxLines = 1, softWrap = false,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun breakName(kind: RuleBreakCostDto.Kind): String = stringResource(
    when (kind) {
        RuleBreakCostDto.Kind.unchecked_rule -> R.string.break_unchecked
        RuleBreakCostDto.Kind.risk_above_limit -> R.string.break_risk
        RuleBreakCostDto.Kind.after_daily_loss_stop -> R.string.break_daily_stop
        RuleBreakCostDto.Kind.over_max_trades_per_day -> R.string.break_max_trades
        RuleBreakCostDto.Kind.in_cooloff -> R.string.break_cooloff
        else -> R.string.break_other
    },
)

/** `Mistakes`: each mistake, how many trades, and what they made in the chosen unit. */
@Composable
private fun MistakesCard(m: MistakesDto, unit: ResultUnit) {
    val rows = mistakeRows(m, unit)
    Panel(spacing = 12.dp) {
        CardHead(stringResource(R.string.analytics_mistakes))
        if (rows.isEmpty()) Text(stringResource(R.string.analytics_none), style = text(13, color = JbColors.dim))
        rows.forEach { row ->
            Column(Modifier.fillMaxWidth()) {
                com.wisdomose.journalbuddy.ui.components.Divider()
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val trades = pluralStringResource(R.plurals.trades_count, row.trades.toInt(), row.trades.toInt())
                        when (val n = row.name) {
                            is MistakeName.Tag -> { Text(n.name, style = text(14)); Text(trades, style = text(12, color = JbColors.dim)) }
                            is MistakeName.Break -> { Text(breakName(n.kind), style = text(14)); Text(trades, style = text(12, color = JbColors.dim)) }
                            is MistakeName.Rule -> { Text(n.text, style = text(14)); Text("${n.setupName} · $trades", style = text(12, color = JbColors.dim)) }
                        }
                    }
                    Text(amount(row.value, unit, m.units.currency), style = text(14, FontWeight.Medium, resultColor(row.value?.signum())))
                }
            }
        }
    }
}
