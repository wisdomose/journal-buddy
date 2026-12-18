package com.wisdomose.journalbuddy.ui.reports

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.wisdomose.journalbuddy.AppContainer
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.ReportDetailDto
import com.wisdomose.journalbuddy.api.models.ReportDto
import com.wisdomose.journalbuddy.data.journal.ActionResult
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.accounts.OnlineFormViewModel
import com.wisdomose.journalbuddy.ui.analytics.ResultUnit
import com.wisdomose.journalbuddy.ui.analytics.formatAmount
import com.wisdomose.journalbuddy.ui.analytics.of
import com.wisdomose.journalbuddy.ui.components.AppScreen
import com.wisdomose.journalbuddy.ui.components.BackHeader
import com.wisdomose.journalbuddy.ui.components.Banner
import com.wisdomose.journalbuddy.ui.components.BannerKind
import com.wisdomose.journalbuddy.ui.components.Chip
import com.wisdomose.journalbuddy.ui.components.Divider
import com.wisdomose.journalbuddy.ui.components.EmptyNote
import com.wisdomose.journalbuddy.ui.components.EquityCurve
import com.wisdomose.journalbuddy.ui.components.ErrorNote
import com.wisdomose.journalbuddy.ui.components.InputField
import com.wisdomose.journalbuddy.ui.components.JbIcons
import com.wisdomose.journalbuddy.ui.components.JbSheet
import com.wisdomose.journalbuddy.ui.components.ListPanel
import com.wisdomose.journalbuddy.ui.components.ListRow
import com.wisdomose.journalbuddy.ui.components.LoadingNote
import com.wisdomose.journalbuddy.ui.components.LucideIcon
import com.wisdomose.journalbuddy.ui.components.OfflineNote
import com.wisdomose.journalbuddy.ui.components.Panel
import com.wisdomose.journalbuddy.ui.components.PickerField
import com.wisdomose.journalbuddy.ui.components.PrimaryButton
import com.wisdomose.journalbuddy.ui.components.RoundIconButton
import com.wisdomose.journalbuddy.ui.components.SectionLabel
import com.wisdomose.journalbuddy.ui.components.Stat
import com.wisdomose.journalbuddy.ui.components.StatStrip
import com.wisdomose.journalbuddy.ui.components.resultColor
import com.wisdomose.journalbuddy.ui.components.text
import com.wisdomose.journalbuddy.ui.containerViewModel
import com.wisdomose.journalbuddy.ui.playbook.DeleteSheet
import com.wisdomose.journalbuddy.ui.theme.JbColors
import com.wisdomose.journalbuddy.ui.trades.DateRangeSheet
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate

/** What both report screens do with a report: fetch its CSV, and find its numbers to print. */
abstract class ReportFilesViewModel(c: AppContainer) : OnlineFormViewModel(c) {
    fun today(): LocalDate = LocalDate.now(zone)

    /** The CSV, read from the server now into the export folder. */
    fun csv(id: String, name: String, onFile: (File) -> Unit) = run({ c.reports.csv(id, csvFileName(name)) }, onFile)

    /** The report's numbers for printing: what the phone kept, else the server's. */
    fun detail(id: String, onReady: (ReportDetailDto) -> Unit) {
        viewModelScope.launch {
            val kept = c.reports.cached(id)
            if (kept != null) onReady(kept) else run({ c.reports.get(id) }, onReady)
        }
    }

    fun saveFailed() {
        problem = R.string.action_failed
    }
}

/**
 * `Mobile — Reports`: the saved reports, latest period first, from `GET /reports` (online only, PLAN.md §9).
 * The last list seen is kept, like Compare's saved views, so it shows offline.
 */
class ReportsViewModel(c: AppContainer) : ReportFilesViewModel(c) {
    val accounts: StateFlow<List<AccountDto>> = dao.accounts().map { rows -> rows.map { it.body }.filter { !it.archived } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    var reports by mutableStateOf<List<ReportDto>?>(null); private set
    var loading by mutableStateOf(true); private set
    var failed by mutableStateOf(false); private set

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            loading = true
            if (reports == null) c.reports.cachedList()?.let { reports = it }
            when (val r = c.reports.list()) {
                is ActionResult.Ok -> { reports = r.value; failed = false }
                ActionResult.Offline -> failed = false
                is ActionResult.Failed -> failed = reports == null
            }
            loading = false
        }
    }

    fun create(form: ReportForm, onDone: (String) -> Unit) = run(
        { c.reports.create(form.name, form.from.toString(), form.to.toString(), form.accountIds.toList(), form.include.dto) },
    ) { report ->
        onDone(report.id)
        load()
    }

    override fun refresh() {
        super.refresh()
        load()
    }
}

/** A report: the numbers kept when it was made (`GET /reports/{id}`), shown and printed alike. */
class ReportViewModel(c: AppContainer, private val id: String) : ReportFilesViewModel(c) {
    var report by mutableStateOf<ReportDetailDto?>(null); private set
    var loading by mutableStateOf(true); private set
    var failed by mutableStateOf(false); private set
    var gone by mutableStateOf(false); private set

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            loading = true
            if (report == null) c.reports.cached(id)?.let { report = it }
            when (val r = c.reports.get(id)) {
                is ActionResult.Ok -> { report = r.value; failed = false }
                ActionResult.Offline -> failed = false
                is ActionResult.Failed -> if (r.status == 404) { report = null; gone = true } else failed = report == null
            }
            loading = false
        }
    }

    fun delete(onDone: () -> Unit) = run({ c.reports.delete(id) }) { onDone() }

    override fun refresh() {
        super.refresh()
        load()
    }
}

@Composable
private fun headlineNet(report: ReportDto, unit: ResultUnit, currency: String): String {
    val v = report.headline.net.of(unit)
    val n = formatAmount(v, unit, currency)
    return if (unit == ResultUnit.Pips && v != null) stringResource(R.string.analytics_pips, n) else n
}

/** `Mobile — Reports`. */
@Composable
fun ReportsScreen(onBack: () -> Unit, onReport: (String) -> Unit) {
    val vm = containerViewModel { ReportsViewModel(it) }
    val online by vm.online.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    val exports = rememberReportExports(onSaveFailed = vm::saveFailed)
    val unit = ResultUnit.of(settings?.displayUnit)
    val currency = settings?.baseCurrency ?: "USD"

    AppScreen(
        onRefresh = vm::refresh,
        header = {
            BackHeader(stringResource(R.string.more_reports), onBack, action = {
                Box(Modifier.testTag("reports-new")) {
                    RoundIconButton(JbIcons.plus, stringResource(R.string.report_new), { vm.problem = null; creating = true }, size = 36.dp, enabled = online)
                }
            })
        },
    ) {
        if (!online) item { OfflineNote(readOnly = true) }
        if (!creating) vm.problem?.let { p -> item { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(p)) } }
        val list = vm.reports
        when {
            list == null && vm.loading -> item { LoadingNote() }
            list == null && vm.failed -> item { ErrorNote(vm::load) }
            list == null -> item { EmptyNote(stringResource(R.string.reports_offline_empty)) }
            list.isEmpty() -> item { EmptyNote(stringResource(R.string.reports_empty)) }
            else -> {
                val (latest, earlier) = splitLatest(list)
                if (latest != null) item {
                    LatestCard(
                        latest, headlineNet(latest, unit, currency), online, vm.busy,
                        onOpen = { onReport(latest.id) },
                        onCsv = { vm.csv(latest.id, latest.name, exports.csv::save) },
                        onPdf = { vm.detail(latest.id) { exports.print(it, unit, vm.zone) } },
                        onShare = { vm.csv(latest.id, latest.name, exports.csv::share) },
                    )
                }
                if (earlier.isNotEmpty()) {
                    item { SectionLabel(stringResource(R.string.reports_earlier)) }
                    item {
                        ListPanel {
                            earlier.forEachIndexed { i, r ->
                                Box(Modifier.testTag("report-row-${r.id}")) {
                                    ListRow(
                                        r.name, first = i == 0, icon = JbIcons.fileText,
                                        sub = reportKind(r.auto, r.headline.trades, r.periodStart, r.periodEnd),
                                        value = headlineNet(r, unit, currency),
                                        onClick = { onReport(r.id) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating) {
        NewReportSheet(
            accounts = accounts,
            today = vm.today(),
            busy = vm.busy,
            problem = vm.problem,
            enabled = online,
            onCreate = { form -> vm.create(form) { id -> creating = false; onReport(id) } },
            onDismiss = { creating = false },
        )
    }
}

/** The frame's `Latest` card: name and kind, three numbers, and CSV · PDF · Share. */
@Composable
private fun LatestCard(
    r: ReportDto,
    net: String,
    online: Boolean,
    busy: Boolean,
    onOpen: () -> Unit,
    onCsv: () -> Unit,
    onPdf: () -> Unit,
    onShare: () -> Unit,
) {
    Panel(Modifier.clickable(role = Role.Button, onClick = onOpen).testTag("report-latest"), spacing = 10.dp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(r.name, style = text(16, FontWeight.Medium), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (r.auto) stringResource(R.string.report_monthly_auto) else stringResource(R.string.report_custom),
                style = text(11, FontWeight.Medium),
                modifier = Modifier.background(JbColors.tint, RoundedCornerShape(99.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HeadNumber(stringResource(R.string.stat_net), net, resultColor(Format.dec(r.headline.net.r)?.signum()))
            HeadNumber(stringResource(R.string.stat_trades), r.headline.trades.toString())
            HeadNumber(stringResource(R.string.stat_win_rate), r.headline.winRate?.let { Format.pct(Format.dec(it)) } ?: "—")
        }
        ExportButtons(online, busy, onCsv, onPdf, onShare)
    }
}

@Composable
private fun RowScope.HeadNumber(label: String, value: String, color: Color = JbColors.text) {
    Column(Modifier.weight(1f).background(JbColors.rail, RoundedCornerShape(10.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = text(11, color = JbColors.sub))
        Text(value, style = text(16, FontWeight.Medium, color), maxLines = 1)
    }
}

/** CSV (saved where the user picks), PDF (printed) and Share (the CSV to another app). CSV needs a connection. */
@Composable
private fun ExportButtons(online: Boolean, busy: Boolean, onCsv: () -> Unit, onPdf: () -> Unit, onShare: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExportButton(JbIcons.download, stringResource(R.string.report_csv), online && !busy, "report-csv", onCsv)
        ExportButton(JbIcons.printer, stringResource(R.string.report_pdf), !busy, "report-pdf", onPdf)
        ExportButton(JbIcons.share2, stringResource(R.string.report_share), online && !busy, "report-share", onShare)
    }
}

@Composable
private fun RowScope.ExportButton(@DrawableRes icon: Int, label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.weight(1f).alpha(if (enabled) 1f else 0.4f).background(JbColors.app, shape).border(1.dp, JbColors.border, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 9.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon(icon, JbColors.text, 15.dp)
        Text(label, style = text(13, FontWeight.Medium))
    }
}

/**
 * A new report (the `Dialog — New report` parts; dialogs aren't built on the phone): its name, period,
 * accounts and the sections it holds. The summary is always in it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewReportSheet(
    accounts: List<AccountDto>,
    today: LocalDate,
    busy: Boolean,
    problem: Int?,
    enabled: Boolean,
    onCreate: (ReportForm) -> Unit,
    onDismiss: () -> Unit,
) {
    var form by remember { mutableStateOf(ReportForm.initial(today)) }
    var picking by remember { mutableStateOf(false) }
    JbSheet(stringResource(R.string.report_new), onDismiss) {
        problem?.let { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(it)) }
        InputField(form.name, { form = form.withName(it) }, label = stringResource(R.string.report_name), tag = "report-name")
        Box(Modifier.testTag("report-period")) {
            PickerField(periodText(form.from, form.to), { picking = true }, label = stringResource(R.string.report_period))
        }
        if (accounts.size > 1) {
            SectionLabel(stringResource(R.string.report_accounts), indent = 0.dp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(stringResource(R.string.all_accounts), form.accountIds.isEmpty(), { form = form.copy(accountIds = emptySet()) })
                accounts.forEach { a ->
                    Chip(a.name, a.id in form.accountIds, {
                        form = form.copy(accountIds = if (a.id in form.accountIds) form.accountIds - a.id else form.accountIds + a.id)
                    }, Modifier.testTag("report-account-${a.id}"))
                }
            }
        }
        SectionLabel(stringResource(R.string.report_include), indent = 0.dp)
        Column {
            val inc = form.include
            CheckRow(stringResource(R.string.report_include_breakdowns), inc.breakdowns, "report-include-breakdowns") { form = form.copy(include = inc.copy(breakdowns = !inc.breakdowns)) }
            CheckRow(stringResource(R.string.report_include_mistakes), inc.mistakes, "report-include-mistakes") { form = form.copy(include = inc.copy(mistakes = !inc.mistakes)) }
            CheckRow(stringResource(R.string.report_include_days), inc.days, "report-include-days") { form = form.copy(include = inc.copy(days = !inc.days)) }
            CheckRow(stringResource(R.string.report_include_trades), inc.trades, "report-include-trades") { form = form.copy(include = inc.copy(trades = !inc.trades)) }
        }
        PrimaryButton(
            stringResource(R.string.report_create), onClick = { onCreate(form) },
            enabled = enabled && form.canCreate, busy = busy, modifier = Modifier.testTag("report-create"),
        )
    }
    if (picking) {
        DateRangeSheet(
            form.from, form.to,
            onApply = { f, t ->
                if (f != null && t != null) form = form.withPeriod(f, t, today)
                picking = false
            },
            onDismiss = { picking = false },
            today = today,
        )
    }
}

/** The dialog's checkbox lines: a 18 box, black with a tick when on. */
@Composable
private fun CheckRow(label: String, checked: Boolean, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(4.dp)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Checkbox, onClick = onClick).padding(vertical = 8.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(18.dp).background(if (checked) JbColors.black else JbColors.app, shape).then(if (checked) Modifier else Modifier.border(1.5.dp, JbColors.border, shape)),
            contentAlignment = Alignment.Center,
        ) { if (checked) LucideIcon(JbIcons.check, JbColors.onBlack, 12.dp) }
        Text(label, style = text(14))
    }
}

/** What the report screen has open. */
private enum class ReportSheet { Delete }

/** A report's screen, laid out as it prints: header lines, figures, the curve, then each section's rows. */
@Composable
fun ReportScreen(id: String, onBack: () -> Unit) {
    val vm = containerViewModel(key = "report-$id") { ReportViewModel(it, id) }
    val online by vm.online.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<ReportSheet?>(null) }
    val exports = rememberReportExports(onSaveFailed = vm::saveFailed)
    val report = vm.report
    val unit = settings?.let { ResultUnit.of(it.displayUnit) } ?: ResultUnit.of(report?.snapshot?.units?.displayUnit)

    AppScreen(
        onRefresh = vm::refresh,
        header = {
            BackHeader(report?.name ?: "", onBack, sub = report?.let { periodText(it.periodStart, it.periodEnd) }, action = {
                Box(Modifier.testTag("report-delete")) {
                    RoundIconButton(JbIcons.trash2, stringResource(R.string.report_delete), { vm.problem = null; sheet = ReportSheet.Delete }, size = 36.dp, enabled = online && report != null)
                }
            })
        },
    ) {
        if (!online) item { OfflineNote(readOnly = true) }
        if (sheet == null) vm.problem?.let { p -> item { Banner(BannerKind.Error, JbIcons.circleAlert, stringResource(p)) } }
        when {
            vm.gone -> item { EmptyNote(stringResource(R.string.report_gone)) }
            report == null && vm.loading -> item { LoadingNote() }
            report == null && vm.failed -> item { ErrorNote(vm::load) }
            report == null -> item { EmptyNote(stringResource(R.string.report_offline_empty)) }
            else -> reportBody(reportDoc(report, unit, vm.zone, exports.labels), online, vm.busy,
                onCsv = { vm.csv(report.id, report.name, exports.csv::save) },
                onPdf = { exports.print(report, unit, vm.zone) },
                onShare = { vm.csv(report.id, report.name, exports.csv::share) },
            )
        }
    }

    val r = report
    when (sheet) {
        ReportSheet.Delete -> if (r != null) {
            DeleteSheet(stringResource(R.string.report_delete_title, r.name), vm.problem, vm.busy, onDelete = { vm.delete { sheet = null; onBack() } }, onDismiss = { sheet = null })
        }
        null -> {}
    }
}

/** Rows a table shows per card: a long trade list becomes several cards, each composed only near the screen. */
private const val ROWS_PER_CARD = 100

private fun LazyListScope.reportBody(doc: ReportDoc, online: Boolean, busy: Boolean, onCsv: () -> Unit, onPdf: () -> Unit, onShare: () -> Unit) {
    item { Text("${doc.accounts} · ${doc.made}", style = text(12, color = JbColors.dim), modifier = Modifier.padding(horizontal = 4.dp)) }
    item { ExportButtons(online, busy, onCsv, onPdf, onShare) }
    doc.stats.chunked(3).forEach { row ->
        item { StatStrip(row.map { Stat(it.label, it.value.text, resultColor(it.value.sign), tag = "report-${it.key}") }) }
    }
    if (doc.curve.isNotEmpty()) item {
        Panel {
            Text(doc.equity, style = text(14, FontWeight.Medium))
            EquityCurve(doc.curve, doc.ifRules)
        }
    }
    doc.tables.forEach { t ->
        val weights = if (t.key == "trades") listOf(0.8f, 1.5f, 1.4f, 1f) else List(t.headers.size) { if (it == 0) 1.8f else 1f }
        val cards = t.rows.chunked(ROWS_PER_CARD).ifEmpty { listOf(emptyList()) }
        cards.forEachIndexed { i, rows ->
            item {
                Panel(Modifier.testTag("report-table-${t.key}-$i"), spacing = 0.dp) {
                    if (i == 0) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(t.title, style = text(14, FontWeight.Medium), modifier = Modifier.weight(1f))
                            t.note?.let { Text(it, style = text(12, color = JbColors.dim)) }
                        }
                        TableRow(t.headers.map { Cell(it) }, weights, header = true)
                    }
                    if (rows.isEmpty()) Text("—", style = text(13, color = JbColors.dim), modifier = Modifier.padding(top = 8.dp))
                    rows.forEach { cells ->
                        Divider()
                        TableRow(cells, weights, header = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun TableRow(cells: List<Cell>, weights: List<Float>, header: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = if (header) 4.dp else 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        cells.forEachIndexed { i, c ->
            Text(
                c.text,
                style = if (header) text(11, FontWeight.Medium, JbColors.dim) else text(13, if (i > 0 && c.sign != 0) FontWeight.Medium else FontWeight.Normal, resultColor(c.sign)),
                textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(weights.getOrElse(i) { 1f }),
            )
        }
    }
}
