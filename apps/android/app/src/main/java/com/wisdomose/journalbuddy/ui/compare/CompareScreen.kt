package com.wisdomose.journalbuddy.ui.compare

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.CompareDto
import com.wisdomose.journalbuddy.api.models.CompareItemDto
import com.wisdomose.journalbuddy.api.models.FindingDto
import com.wisdomose.journalbuddy.api.models.RuleDifferencesDto
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.analytics.AnalyticsRange
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.BackHeader
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.ErrorNote
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.LineChart
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.Panel
import com.wisdomose.journalbuddy.ui.components.RoundIconButton
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.playbook.PanelHead
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.trades.DateRangeSheet

private const val SHEET_NONE = 0
private const val SHEET_PICK = 1
private const val SHEET_SAVED = 2
private const val SHEET_RANGE = 3

/**
 * `Mobile — Compare`: chips for the picked items (tap to change them in `Sheet — Add to compare`), the equity
 * in R by trade number, plain findings, the metrics side by side with the best marked, and the rules that
 * differ between two variants of one setup. [items] is [ComparePick.encode]d; [pick] opens the sheet first.
 */
@Composable
fun CompareScreen(items: String, pick: Boolean, onBack: () -> Unit, firstSetup: String? = null) {
    val vm = containerViewModel { CompareViewModel(it, ComparePick.decode(items)) }
    val online by vm.online.collectAsStateWithLifecycle()
    val setups by vm.setups.collectAsStateWithLifecycle()
    var sheet by rememberSaveable { mutableIntStateOf(if (pick) SHEET_PICK else SHEET_NONE) }
    val all = setups ?: emptyList()
    val chipNames = labels(vm.picks.map { pickName(it, all) })
    val period = periodLabel(vm.range)

    AppScreen(
        onRefresh = vm::refresh,
        header = {
            BackHeader(stringResource(R.string.compare_title), onBack, action = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RoundIconButton(JbIcons.calendar, stringResource(R.string.analytics_period), onClick = { sheet = SHEET_RANGE }, size = 36.dp)
                    Box(Modifier.testTag("compare-saved")) {
                        RoundIconButton(JbIcons.bookmark, stringResource(R.string.compare_saved), onClick = { vm.problem = null; sheet = SHEET_SAVED }, size = 36.dp)
                    }
                }
            })
        },
    ) {
        if (!online) item { OfflineNote(readOnly = true) }
        item { PickChips(chipNames) { sheet = SHEET_PICK } }
        val result = vm.result
        when {
            vm.picks.size < MIN_PICKS -> item { EmptyNote(stringResource(R.string.compare_pick_hint)) }
            result == null && vm.loading -> item { LoadingNote() }
            result == null && vm.failed -> item { ErrorNote(vm::retry) }
            result == null -> item { EmptyNote(stringResource(R.string.compare_offline_empty)) }
            else -> compare(result, period)
        }
    }

    val close = { sheet = SHEET_NONE }
    when (sheet) {
        SHEET_PICK -> AddToCompareSheet(all, vm.picks, firstSetup, onApply = { vm.pick(it); close() }, onDismiss = close)
        SHEET_SAVED -> SavedSheet(vm, period, onOpen = { vm.open(it); close() }, onDismiss = close)
        SHEET_RANGE -> {
            val today = vm.today()
            val (from, to) = vm.range.days(today)
            DateRangeSheet(from, to, onApply = { f, t -> vm.pickRange(f, t); close() }, onDismiss = close, today = today)
        }
    }
}

@Composable
fun periodLabel(range: AnalyticsRange): String {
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

fun seriesColor(index: Int): Color = JbColors.series[index % JbColors.series.size]

/** The 12×4 colour mark of an item's line. */
@Composable
fun Swatch(index: Int, width: Dp = 12.dp) {
    Box(Modifier.size(width, 4.dp).background(seriesColor(index), RoundedCornerShape(2.dp)))
}

/** `Chips`: a pill per item with its line's colour, and a "+" pill; any of them opens the sheet. */
@Composable
private fun PickChips(names: List<String>, onClick: () -> Unit) {
    val shape = RoundedCornerShape(99.dp)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        names.forEachIndexed { i, name ->
            Row(
                Modifier.background(JbColors.app, shape).border(1.dp, JbColors.border, shape).clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 10.dp, vertical = 6.dp).testTag("compare-chip-$i"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Swatch(i)
                Text(name, style = text(13, FontWeight.Medium), maxLines = 1)
            }
        }
        Box(
            Modifier.border(1.dp, JbColors.border, shape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp).testTag("compare-add"),
            contentAlignment = Alignment.Center,
        ) { LucideIcon(JbIcons.plus, JbColors.text, 15.dp, stringResource(R.string.compare_add)) }
    }
}

private fun LazyListScope.compare(result: CompareDto, period: String) {
    val names = labels(result.items.map { Named(it.name, it.setupName, whole = it.variantId == null) })
    val byRef = result.items.mapIndexed { i, item -> item.ref to i }.toMap()
    item {
        Panel(spacing = 10.dp) {
            PanelHead(stringResource(R.string.compare_equity), period)
            LineChart(chartLines(result.items.map { it.series }), result.items.indices.map(::seriesColor), Modifier.testTag("compare-chart"))
        }
    }
    if (result.findings.isNotEmpty()) item { FindingsPanel(result.findings, byRef, names) }
    item { MetricsTable(result, names) }
    if (result.ruleDifferences.isNotEmpty()) item { DifferencesPanel(result.ruleDifferences, byRef, names) }
}

@DrawableRes
private fun findingIcon(kind: FindingDto.Kind): Int = when (kind) {
    FindingDto.Kind.higher_avg_r -> JbIcons.trendingUp
    FindingDto.Kind.smaller_dip -> JbIcons.shield
    FindingDto.Kind.higher_win_rate -> JbIcons.target
    FindingDto.Kind.more_rules_followed -> JbIcons.listChecks
    FindingDto.Kind.small_sample -> JbIcons.hourglass
    FindingDto.Kind.no_trades -> JbIcons.circleSlash
    else -> JbIcons.circleAlert
}

/** A finding worded here from its kind and values; the server's English `text` for a kind this app doesn't know. */
@Composable
private fun findingText(f: FindingDto, byRef: Map<String, Int>, names: List<String>): String {
    val name = byRef[f.item]?.let(names::get) ?: return f.text
    val r = { v: String? -> Format.r(Format.dec(v)) }
    val pct = { v: String? -> Format.pct(Format.dec(v)) }
    return when (f.kind) {
        FindingDto.Kind.higher_avg_r -> stringResource(R.string.finding_higher_avg_r, name, r(f.value), r(f.otherValue))
        FindingDto.Kind.smaller_dip -> stringResource(R.string.finding_smaller_dip, name, r(f.value), r(f.otherValue))
        FindingDto.Kind.higher_win_rate -> stringResource(R.string.finding_higher_win_rate, name, pct(f.value), pct(f.otherValue))
        FindingDto.Kind.more_rules_followed -> stringResource(R.string.finding_more_rules_followed, name, pct(f.value), pct(f.otherValue))
        FindingDto.Kind.small_sample -> {
            val n = f.value?.toIntOrNull()
            val of = f.otherValue?.toIntOrNull()
            if (n != null && of != null) stringResource(R.string.finding_small_sample, name, n, of) else f.text
        }
        FindingDto.Kind.no_trades -> stringResource(R.string.finding_no_trades, name)
        else -> f.text
    }
}

/** `Findings`: "What the numbers say", a line per finding with its icon. */
@Composable
private fun FindingsPanel(findings: List<FindingDto>, byRef: Map<String, Int>, names: List<String>) {
    Panel(spacing = 10.dp) {
        PanelHead(stringResource(R.string.compare_findings))
        findings.forEach { f ->
            Row(Modifier.fillMaxWidth().testTag("finding-${f.kind.value}"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LucideIcon(findingIcon(f.kind), JbColors.sub, 15.dp)
                Text(findingText(f, byRef, names), style = text(13).copy(lineHeight = 18.sp), modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun metricLabel(m: Metric): String = stringResource(
    when (m) {
        Metric.Trades -> R.string.stat_trades
        Metric.WinRate -> R.string.stat_win_rate
        Metric.AvgR -> R.string.compare_average_r
        Metric.Net -> R.string.compare_net
        Metric.ProfitFactor -> R.string.compare_profit_factor
        Metric.WorstDip -> R.string.compare_worst_dip
        Metric.RulesFollowed -> R.string.compare_rules_followed
        Metric.BestSession -> R.string.compare_best_session
    },
)

@Composable
private fun sessionName(s: CompareItemDto.BestSession?): String = when (s) {
    CompareItemDto.BestSession.asia -> stringResource(R.string.session_asia)
    CompareItemDto.BestSession.london -> stringResource(R.string.session_london)
    CompareItemDto.BestSession.new_york -> stringResource(R.string.session_new_york)
    CompareItemDto.BestSession.overlap -> stringResource(R.string.session_overlap)
    else -> "—"
}

/** A cell's text and colour. */
@Composable
private fun cell(m: Metric, i: CompareItemDto): Pair<String, Color> = when (m) {
    Metric.Trades -> i.trades.toString() to JbColors.text
    Metric.WinRate -> (i.winRate?.let { Format.pct(Format.dec(it)) } ?: "—") to JbColors.text
    Metric.AvgR -> Format.r(i.avgR) to resultColor(Format.dec(i.avgR)?.signum())
    Metric.Net -> (if (i.trades > 0) Format.r(i.netR) else "—") to resultColor(Format.dec(i.netR)?.signum())
    Metric.ProfitFactor -> profitFactorText(i.profitFactor, i.netR, i.trades) to JbColors.text
    Metric.WorstDip -> (if (i.trades > 0) Format.r(i.worstDipR) else "—") to (if (negative(i.worstDipR)) JbColors.loss else JbColors.text)
    Metric.RulesFollowed -> (i.rulesFollowedPct?.let { Format.pct(Format.dec(it)) } ?: "—") to JbColors.text
    Metric.BestSession -> sessionName(i.bestSession) to JbColors.text
}

/** `Table`: a column per item; the best value of each metric in medium weight, as the frame marks it. */
@Composable
private fun MetricsTable(result: CompareDto, names: List<String>) {
    val shape = RoundedCornerShape(14.dp)
    val column = if (result.items.size >= 4) 58.dp else 64.dp
    Column(Modifier.fillMaxWidth().background(JbColors.app, shape).border(1.dp, JbColors.border, shape).padding(1.dp)) {
        Row(
            Modifier.fillMaxWidth().background(JbColors.rail, RoundedCornerShape(topStart = 13.dp, topEnd = 13.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f))
            names.forEachIndexed { i, name ->
                Column(Modifier.width(column), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Swatch(i, 10.dp)
                    Text(name, style = text(13, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
                }
            }
        }
        Metric.entries.forEach { m ->
            Divider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(metricLabel(m), style = text(13, color = JbColors.sub), modifier = Modifier.weight(1f), maxLines = 2)
                result.items.forEachIndexed { col, item ->
                    val (value, color) = cell(m, item)
                    val best = isBest(result.best, m, item.ref)
                    Text(
                        value,
                        style = text(13, if (best) FontWeight.Medium else FontWeight.Normal, color),
                        textAlign = TextAlign.End, maxLines = 1,
                        modifier = Modifier.width(column).testTag("cell-${m.name}-$col" + if (best) "-best" else ""),
                    )
                }
            }
        }
    }
}

/** "What's different": for each two variants of one setup, the rules that differ, each side marked with its line's colour. */
@Composable
private fun DifferencesPanel(pairs: List<RuleDifferencesDto>, byRef: Map<String, Int>, names: List<String>) {
    Panel(spacing = 12.dp) {
        PanelHead(stringResource(R.string.compare_differs))
        pairs.forEach { pair ->
            val a = byRef[pair.a] ?: return@forEach
            val b = byRef[pair.b] ?: return@forEach
            Text(stringResource(R.string.compare_pair, names[a], names[b]), style = text(12, color = JbColors.dim))
            if (pair.differences.isEmpty()) {
                Text(stringResource(R.string.compare_rules_all_same), style = text(12, color = JbColors.sub))
                return@forEach
            }
            pair.differences.forEach { d ->
                val shape = RoundedCornerShape(8.dp)
                Column(
                    Modifier.fillMaxWidth().background(JbColors.rail, shape).border(1.dp, JbColors.border, shape).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val number = (d.numberA ?: d.numberB)?.toInt()
                    if (number != null) Text(stringResource(R.string.compare_rule, number), style = text(12, color = JbColors.sub))
                    DiffLine(a, d.textA)
                    DiffLine(b, d.textB)
                }
            }
            if (pair.same.isNotEmpty()) Text(stringResource(R.string.compare_rules_same, ruleNumbers(pair.same)), style = text(12, color = JbColors.sub))
        }
    }
}

@Composable
private fun DiffLine(index: Int, rule: String?) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(seriesColor(index), RoundedCornerShape(2.dp)))
        Text(
            rule ?: stringResource(R.string.compare_rule_missing),
            style = text(13, color = if (rule == null) JbColors.dim else JbColors.text).copy(lineHeight = 18.sp),
            modifier = Modifier.weight(1f),
        )
    }
}
