package com.wisdomose.journalbuddy.ui.reports

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import com.wisdomose.journalbuddy.R
import com.wisdomose.journalbuddy.api.models.ReportDetailDto
import com.wisdomose.journalbuddy.api.models.RuleBreakCostDto
import com.wisdomose.journalbuddy.ui.analytics.breakName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The words of [ReportDoc], from string resources. */
@Composable
fun reportLabels(): ReportLabels = ReportLabels(
    net = stringResource(R.string.stat_net),
    trades = stringResource(R.string.stat_trades),
    winRate = stringResource(R.string.stat_win_rate),
    avgR = stringResource(R.string.stat_avg_r),
    profitFactor = stringResource(R.string.compare_profit_factor),
    rulesBroken = stringResource(R.string.stat_rules_broken),
    equity = stringResource(R.string.dash_equity),
    bySession = stringResource(R.string.report_by_session),
    bySetup = stringResource(R.string.report_by_setup),
    byPair = stringResource(R.string.report_by_pair),
    session = stringResource(R.string.analytics_by_session),
    setup = stringResource(R.string.analytics_by_setup),
    pair = stringResource(R.string.analytics_by_pair),
    mistakes = stringResource(R.string.report_include_mistakes),
    mistake = stringResource(R.string.report_mistake),
    days = stringResource(R.string.report_include_days),
    day = stringResource(R.string.report_day),
    tradeList = stringResource(R.string.report_include_trades),
    result = stringResource(R.string.report_result),
    open = stringResource(R.string.trade_open),
    long = stringResource(R.string.direction_long),
    short = stringResource(R.string.direction_short),
    noSession = stringResource(R.string.analytics_no_session),
    noSetup = stringResource(R.string.no_setup),
    allAccounts = stringResource(R.string.all_accounts),
    pips = stringResource(R.string.analytics_pips),
    shownOf = stringResource(R.string.report_shown_of),
    made = stringResource(R.string.report_made),
    sessions = mapOf(
        "asia" to stringResource(R.string.session_asia),
        "london" to stringResource(R.string.session_london),
        "overlap" to stringResource(R.string.session_overlap),
        "new_york" to stringResource(R.string.session_new_york),
    ),
    breaks = RuleBreakCostDto.Kind.entries.associateWith { breakName(it) },
)

/** "Monthly · 47 trades" for the monthly job's reports, "Custom · 2 Nov – 4 Dec 2026" for the rest. */
@Composable
fun reportKind(auto: Boolean, trades: Long, periodStart: String, periodEnd: String): String =
    if (auto) "${stringResource(R.string.report_monthly)} · ${pluralStringResource(R.plurals.trades_count, trades.toInt(), trades.toInt())}"
    else "${stringResource(R.string.report_custom)} · ${periodText(periodStart, periodEnd)}"

/**
 * Prints a report through Android's print framework (PLAN.md §8): the page is laid out by a WebView, which
 * hands the print dialog a paginated document, so "Save as PDF" makes a PDF with real text. The WebView is
 * held here until it has given the print framework its adapter.
 */
class ReportPrinter(private val context: Context, private val scope: CoroutineScope) {
    private var view: WebView? = null

    fun print(doc: ReportDoc, jobName: String) {
        scope.launch {
            val html = reportHtml(doc, withContext(Dispatchers.IO) { geistCss(context) })
            val web = WebView(context)
            web.webViewClient = object : WebViewClient() {
                // The page is ours and links nowhere.
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                override fun onPageFinished(page: WebView, url: String?) {
                    if (view !== page) return
                    val printing = context.getSystemService(PrintManager::class.java)
                    printing.print(jobName, page.createPrintDocumentAdapter(jobName), PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build())
                    view = null
                }
            }
            view = web
            web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        }
    }

    private companion object {
        /** Geist, embedded: the page loads nothing from outside. */
        fun geistCss(context: Context): String {
            fun face(res: Int, weight: Int): String {
                val bytes = context.resources.openRawResource(res).use { it.readBytes() }
                return "@font-face{font-family:Geist;font-weight:$weight;src:url(data:font/ttf;base64,${Base64.encodeToString(bytes, Base64.NO_WRAP)}) format('truetype')}"
            }
            return face(R.font.geist_regular, 400) + face(R.font.geist_medium, 500)
        }
    }
}

/**
 * The CSV's two ways out: saved where the user picks (Storage Access Framework), or handed to another app
 * through the share sheet (a FileProvider URI for the file in the export folder).
 */
class ReportCsv(private val context: Context, private val scope: CoroutineScope) {
    /** Opens the system's "save as" for a file name; set by [rememberReportExports]. */
    var pickSaveTo: (String) -> Unit = {}
    private var pending: File? = null

    fun save(file: File) {
        pending = file
        pickSaveTo(file.name)
    }

    /** Where the user chose to save [pending]; null when they backed out. */
    fun saveTo(uri: Uri?, onFailed: () -> Unit) {
        val file = pending ?: return
        pending = null
        if (uri == null) return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } != null }.getOrDefault(false)
            }
            if (!ok) onFailed()
        }
    }

    fun share(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(CSV_TYPE)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TITLE, file.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The read grant travels with the clip, through the chooser to the app picked.
        send.clipData = ClipData.newRawUri(file.name, uri)
        context.startActivity(Intent.createChooser(send, null))
    }

    companion object {
        const val CSV_TYPE = "text/csv"
    }
}

/** What a reports screen exports with: the CSV's save and share, and the printer. */
class ReportExports(val csv: ReportCsv, val printer: ReportPrinter, val labels: ReportLabels)

@Composable
fun rememberReportExports(onSaveFailed: () -> Unit): ReportExports {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val failed by rememberUpdatedState(onSaveFailed)
    val csv = remember(context) { ReportCsv(context, scope) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ReportCsv.CSV_TYPE)) { uri -> csv.saveTo(uri) { failed() } }
    SideEffect { csv.pickSaveTo = { name -> launcher.launch(name) } }
    val labels = reportLabels()
    val printer = remember(context) { ReportPrinter(context, scope) }
    return remember(csv, printer, labels) { ReportExports(csv, printer, labels) }
}

/** The report laid out in [unit] and printed. */
fun ReportExports.print(report: ReportDetailDto, unit: com.wisdomose.journalbuddy.ui.analytics.ResultUnit, zone: java.time.ZoneId) =
    printer.print(reportDoc(report, unit, zone, labels), pdfJobName(report.name))
