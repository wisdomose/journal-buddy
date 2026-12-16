package com.wisdomose.journalbuddy.ui.trades

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.components.Chip
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.SectionLabel
import com.wisdomose.journalbuddy.ui.components.Segmented
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.main.sessionLabel
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.theme.JbShapes
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

private val SESSIONS = listOf(TradeDto.Session.asia, TradeDto.Session.london, TradeDto.Session.overlap, TradeDto.Session.new_york)

/** `Sheet — Filter trades`. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilterSheet(
    initial: TradeFilter,
    setups: List<SetupDto>,
    accounts: List<AccountDto>,
    count: (TradeFilter) -> Int,
    onApply: (TradeFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    var f by remember { mutableStateOf(initial) }
    var dateSheet by remember { mutableStateOf(false) }
    JbSheet(
        stringResource(R.string.filter),
        onDismiss,
        headerAction = {
            Text(stringResource(R.string.reset), style = text(14, FontWeight.Medium, JbColors.sub), modifier = Modifier.clickable(role = Role.Button) { f = TradeFilter(query = f.query) })
        },
    ) {
        SectionLabel(stringResource(R.string.filter_result), Modifier.padding(start = 0.dp))
        Segmented(
            listOf(
                TradeFilter.Result.All to stringResource(R.string.filter_all),
                TradeFilter.Result.Wins to stringResource(R.string.filter_wins),
                TradeFilter.Result.Losses to stringResource(R.string.filter_losses),
                TradeFilter.Result.RuleBroken to stringResource(R.string.filter_rule_broken),
            ),
            f.result, { f = f.copy(result = it) },
        )
        SectionLabel(stringResource(R.string.filter_session))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SESSIONS.forEach { s -> Chip(sessionLabel(s)!!, s in f.sessions, { f = f.copy(sessions = f.sessions.toggle(s)) }) }
        }
        if (setups.isNotEmpty()) {
            SectionLabel(stringResource(R.string.filter_setup))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                setups.filter { !it.archived }.forEach { s -> Chip(s.name, s.id in f.setupIds, { f = f.copy(setupIds = f.setupIds.toggle(s.id)) }) }
            }
        }
        if (accounts.size > 1) {
            SectionLabel(stringResource(R.string.filter_account))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                accounts.filter { !it.archived }.forEach { a -> Chip(a.name, a.id in f.accountIds, { f = f.copy(accountIds = f.accountIds.toggle(a.id)) }) }
            }
        }
        SectionLabel(stringResource(R.string.filter_date))
        Row(
            Modifier.fillMaxWidth().border(1.dp, JbColors.border, JbShapes.button).clickable(role = Role.Button) { dateSheet = true }.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LucideIcon(JbIcons.calendar, JbColors.text, 17.dp)
            Text(rangeLabel(f.from, f.to), style = text(14), modifier = Modifier.weight(1f))
            LucideIcon(JbIcons.chevronRight, JbColors.dim, 16.dp)
        }
        val n = count(f)
        PrimaryButton(pluralStringResource(R.plurals.filter_show, n, n), onClick = { onApply(f) })
    }
    if (dateSheet) {
        DateRangeSheet(f.from, f.to, onApply = { from, to -> f = f.copy(from = from, to = to); dateSheet = false }, onDismiss = { dateSheet = false })
    }
}

private fun <T> Set<T>.toggle(v: T) = if (v in this) this - v else this + v

@Composable
private fun rangeLabel(from: LocalDate?, to: LocalDate?): String = when {
    from == null && to == null -> stringResource(R.string.range_all_time)
    from != null && to != null -> "${Format.date(from)} – ${Format.date(to)}"
    from != null -> stringResource(R.string.range_since, Format.date(from))
    else -> stringResource(R.string.range_until, Format.date(to!!))
}

/** `Sheet — Date range`: presets, then a month to pick the first and last day on. */
@Composable
fun DateRangeSheet(initialFrom: LocalDate?, initialTo: LocalDate?, onApply: (LocalDate?, LocalDate?) -> Unit, onDismiss: () -> Unit) {
    val today = LocalDate.now()
    var from by remember { mutableStateOf(initialFrom) }
    var to by remember { mutableStateOf(initialTo) }
    var month by remember { mutableStateOf(YearMonth.from(initialTo ?: today)) }
    val presets = listOf(
        stringResource(R.string.range_this_week) to (today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) to today),
        stringResource(R.string.range_this_month) to (today.withDayOfMonth(1) to today),
        stringResource(R.string.range_last_90) to (today.minusDays(89) to today),
        stringResource(R.string.range_this_year) to (today.withDayOfYear(1) to today),
    )
    JbSheet(stringResource(R.string.range_title), onDismiss) {
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { (label, range) ->
                Chip(label, from == range.first && to == range.second, { from = range.first; to = range.second; month = YearMonth.from(range.second) })
            }
        }
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                LucideIcon(JbIcons.chevronLeft, JbColors.text, 18.dp, stringResource(R.string.previous_month), Modifier.clickable(role = Role.Button) { month = month.minusMonths(1) })
                Text(Format.monthYear(month.atDay(1)), style = text(14, FontWeight.Medium))
                LucideIcon(JbIcons.chevronRight, JbColors.text, 18.dp, stringResource(R.string.next_month), Modifier.clickable(role = Role.Button) { month = month.plusMonths(1) })
            }
            Weekdays(12)
            monthWeeks(month).forEach { week ->
                Row(Modifier.fillMaxWidth()) {
                    week.forEach { day ->
                        Box(Modifier.weight(1f).height(40.dp), contentAlignment = Alignment.Center) {
                            if (day != null) {
                                val end = day == from || day == to
                                val inside = from != null && to != null && day > from && day < to
                                val future = day > today
                                Box(
                                    Modifier.size(36.dp).background(if (end) JbColors.black else if (inside) JbColors.tint else JbColors.app, CircleShape)
                                        .clickable(enabled = !future, role = Role.Button) {
                                            val f = from
                                            when {
                                                f == null || to != null -> { from = day; to = null }
                                                day < f -> { from = day; to = f }
                                                else -> to = day
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        day.dayOfMonth.toString(),
                                        style = text(14, if (end) FontWeight.Medium else FontWeight.Normal, if (end) JbColors.onBlack else if (future) JbColors.dim else JbColors.text),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        val f = from
        val t = to ?: from
        if (f != null && t != null) {
            val days = ChronoUnit.DAYS.between(f, t).toInt() + 1
            Text("${Format.date(f)} – ${Format.date(t)} · ${pluralStringResource(R.plurals.days, days, days)}", style = text(13, color = JbColors.sub))
        }
        PrimaryButton(stringResource(R.string.apply), onClick = { onApply(from, to ?: from) })
    }
}

/** M T W T F S S, Monday first as the frames have it. */
@Composable
fun Weekdays(size: Int) {
    Row(Modifier.fillMaxWidth()) {
        stringResource(R.string.weekday_initials).split(",").forEach {
            Text(it, style = text(size, color = JbColors.dim), textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        }
    }
}

/** A month as weeks of seven, Monday first, with nulls outside the month. */
fun monthWeeks(month: YearMonth): List<List<LocalDate?>> {
    val lead = month.atDay(1).dayOfWeek.value - 1
    val cells = List(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
    return cells.chunked(7).map { it + List(7 - it.size) { null } }
}
