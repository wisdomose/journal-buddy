package com.wisdomose.journalbuddy.ui.reports

import com.wisdomose.journalbuddy.api.models.AmountsDto
import com.wisdomose.journalbuddy.api.models.BreakdownGroupDto
import com.wisdomose.journalbuddy.api.models.NullableAmountsDto
import com.wisdomose.journalbuddy.api.models.ReportDetailDto
import com.wisdomose.journalbuddy.api.models.ReportTradeDto
import com.wisdomose.journalbuddy.api.models.RuleBreakCostDto
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.analytics.MistakeName
import com.wisdomose.journalbuddy.ui.analytics.ResultUnit
import com.wisdomose.journalbuddy.ui.analytics.formatAmount
import com.wisdomose.journalbuddy.ui.analytics.mistakeRows
import com.wisdomose.journalbuddy.ui.analytics.of
import com.wisdomose.journalbuddy.ui.compare.profitFactorText
import java.math.BigDecimal
import java.time.ZoneId

/** The words a report is laid out with, read from string resources by the screen. */
data class ReportLabels(
    val net: String,
    val trades: String,
    val winRate: String,
    val avgR: String,
    val profitFactor: String,
    val rulesBroken: String,
    val equity: String,
    val bySession: String,
    val bySetup: String,
    val byPair: String,
    val session: String,
    val setup: String,
    val pair: String,
    val mistakes: String,
    val mistake: String,
    val days: String,
    val day: String,
    val tradeList: String,
    val result: String,
    val open: String,
    val long: String,
    val short: String,
    val noSession: String,
    val noSetup: String,
    val allAccounts: String,
    /** "%1$s pips". */
    val pips: String,
    /** "Latest %1$d of %2$d". */
    val shownOf: String,
    /** "Made %1$s". */
    val made: String,
    val sessions: Map<String, String>,
    val breaks: Map<RuleBreakCostDto.Kind, String>,
)

/** A figure: its text and whether it reads as a gain (1), a loss (−1) or neither (0). */
data class Cell(val text: String, val sign: Int = 0)

/** A section of rows under a title; the first column names the row, the rest are figures. */
data class DocTable(val key: String, val title: String, val note: String?, val headers: List<String>, val rows: List<List<Cell>>)

/** One stat of the header strip; [key] tags it on screen. */
data class DocStat(val key: String, val label: String, val value: Cell)

/**
 * A report as the screen and the printed page both lay it out (PLAN.md §8: the report screen is what is
 * printed). [curve] and [ifRules] are the equity curve's points in the shown unit; empty without trades.
 */
data class ReportDoc(
    val title: String,
    val period: String,
    val accounts: String,
    val made: String,
    val stats: List<DocStat>,
    /** The equity curve's title. */
    val equity: String,
    val curve: List<Float>,
    val ifRules: List<Float>,
    val tables: List<DocTable>,
)

private fun sign(v: BigDecimal?): Int = v?.signum() ?: 0

private fun amountText(value: BigDecimal?, unit: ResultUnit, currency: String, labels: ReportLabels): String {
    val n = formatAmount(value, unit, currency)
    return if (unit == ResultUnit.Pips && value != null) labels.pips.format(n) else n
}

private fun amount(a: AmountsDto, unit: ResultUnit, currency: String, labels: ReportLabels): Cell =
    a.of(unit).let { Cell(amountText(it, unit, currency, labels), sign(it)) }

private fun NullableAmountsDto.of(unit: ResultUnit): BigDecimal? = Format.dec(
    when (unit) {
        ResultUnit.R -> r
        ResultUnit.Money -> money
        ResultUnit.Pips -> pips
    },
)

private fun winRate(value: String?): String = value?.let { Format.pct(Format.dec(it)) } ?: "—"

/** The report's numbers, in [unit], as rows and figures. */
fun reportDoc(report: ReportDetailDto, unit: ResultUnit, zone: ZoneId, labels: ReportLabels): ReportDoc {
    val snap = report.snapshot
    val s = snap.summary
    val currency = snap.units.currency
    val include = ReportInclude.of(report.include)
    val accounts = if (report.accountIds.isEmpty()) labels.allAccounts else snap.accounts.joinToString(", ") { it.name }

    val stats = listOf(
        DocStat("net", labels.net, amount(s.net, unit, currency, labels)),
        DocStat("trades", labels.trades, Cell(s.trades.toString())),
        DocStat("win-rate", labels.winRate, Cell(winRate(s.winRate))),
        DocStat("avg-r", labels.avgR, Cell(Format.r(s.avgR), sign(Format.dec(s.avgR)))),
        DocStat("profit-factor", labels.profitFactor, Cell(profitFactorText(s.profitFactor, s.net.r, s.trades))),
        DocStat("rules-broken", labels.rulesBroken, Cell(s.ruleBroken.toString(), if (s.ruleBroken > 0) -1 else 0)),
    )

    fun breakdown(key: String, title: String, first: String, groups: List<BreakdownGroupDto>, name: (BreakdownGroupDto) -> String) =
        DocTable(
            key, title, null, listOf(first, labels.trades, labels.winRate, labels.net),
            groups.map { g -> listOf(Cell(name(g)), Cell(g.trades.toString()), Cell(winRate(g.winRate)), amount(g.net, unit, currency, labels)) },
        )

    val tables = buildList {
        if (include.breakdowns) {
            add(breakdown("session", labels.bySession, labels.session, snap.bySession) { labels.sessions[it.key] ?: labels.noSession })
            add(breakdown("setup", labels.bySetup, labels.setup, snap.bySetup) { g -> g.name ?: g.setupName ?: labels.noSetup })
            add(breakdown("pair", labels.byPair, labels.pair, snap.byInstrument) { g -> g.name ?: g.key })
        }
        val m = snap.mistakes
        if (include.mistakes && m != null) {
            val rows = mistakeRows(m, unit).map { row ->
                val name = when (val n = row.name) {
                    is MistakeName.Tag -> n.name
                    is MistakeName.Break -> labels.breaks[n.kind] ?: n.kind.value
                    is MistakeName.Rule -> "${n.text} · ${n.setupName}"
                }
                listOf(Cell(name), Cell(row.trades.toString()), Cell(amountText(row.value, unit, currency, labels), sign(row.value)))
            }
            add(DocTable("mistakes", labels.mistakes, null, listOf(labels.mistake, labels.trades, labels.net), rows))
        }
        if (include.days) {
            add(
                DocTable(
                    "days", labels.days, null, listOf(labels.day, labels.trades, labels.net),
                    snap.days.map { d -> listOf(Cell(Format.day(d.date)), Cell(d.trades.toString()), amount(d.net, unit, currency, labels)) },
                ),
            )
        }
        if (include.trades) {
            val note = if (snap.tradesTotal > snap.trades.size) labels.shownOf.format(snap.trades.size, snap.tradesTotal) else null
            add(
                DocTable(
                    "trades", labels.tradeList, note, listOf(labels.day, labels.pair, labels.setup, labels.result),
                    snap.trades.map { t ->
                        val direction = if (t.direction == ReportTradeDto.Direction.short) labels.short else labels.long
                        val setup = listOfNotNull(t.setupName, t.variantKey).joinToString(" ").ifEmpty { labels.noSetup }
                        val result = if (t.status == ReportTradeDto.Status.open) Cell(labels.open)
                        else t.amounts.of(unit).let { Cell(amountText(it, unit, currency, labels), sign(it)) }
                        listOf(Cell(Format.monthDay(t.day)), Cell("${t.symbol} $direction"), Cell(setup), result)
                    },
                ),
            )
        }
    }

    return ReportDoc(
        title = report.name,
        period = periodText(report.periodStart, report.periodEnd),
        accounts = accounts,
        made = labels.made.format(Format.date(snap.generatedAt, zone)),
        stats = stats,
        equity = labels.equity,
        curve = s.equityCurve.map { it.total.of(unit)?.toFloat() ?: 0f },
        ifRules = s.equityCurve.map { it.rulesFollowed.of(unit)?.toFloat() ?: 0f },
        tables = tables,
    )
}

private fun esc(s: String): String = buildString(s.length) {
    for (ch in s) when (ch) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '"' -> append("&quot;")
        '\'' -> append("&#39;")
        else -> append(ch)
    }
}

private fun cls(c: Cell): String = when {
    c.sign > 0 -> " gain"
    c.sign < 0 -> " loss"
    else -> ""
}

/**
 * The equity curve as an SVG of [width]×[height]: the total in black over the "rules followed" line in grey,
 * both starting at 0, like the screen's chart. Null with no points.
 */
fun curveSvg(curve: List<Float>, ifRules: List<Float>, width: Int = 600, height: Int = 120): String? {
    if (curve.isEmpty()) return null
    val total = listOf(0f) + curve
    val ruled = listOf(0f) + ifRules
    val lo = (total + ruled).min()
    val hi = (total + ruled).max()
    val span = (hi - lo).takeIf { it > 0f } ?: 1f
    fun points(series: List<Float>) = series.mapIndexed { i, v ->
        val x = if (series.size == 1) 0f else width * i.toFloat() / (series.size - 1)
        val y = height - 2f - (v - lo) / span * (height - 4f)
        "%.1f,%.1f".format(java.util.Locale.ROOT, x, y)
    }.joinToString(" ")
    return "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 $width $height\" width=\"100%\" height=\"${height}\" preserveAspectRatio=\"none\">" +
        "<polyline fill=\"none\" stroke=\"#A8A8A8\" stroke-width=\"1.5\" points=\"${points(ruled)}\"/>" +
        "<polyline fill=\"none\" stroke=\"#0E0E0E\" stroke-width=\"2\" points=\"${points(total)}\"/></svg>"
}

/**
 * The printed report: one HTML page that Android's print framework paginates (PLAN.md §8, "Save as PDF").
 * [fontCss] declares Geist (`@font-face`), so the PDF reads like the app; nothing else is loaded.
 */
fun reportHtml(doc: ReportDoc, fontCss: String): String = buildString {
    append("<!doctype html><html><head><meta charset=\"utf-8\"><title>").append(esc(doc.title)).append("</title><style>")
    append(fontCss)
    append(
        """
        @page{margin:14mm}
        body{font-family:Geist,sans-serif;color:#111111;font-size:10pt;margin:0}
        h1{font-size:18pt;font-weight:500;margin:0 0 2pt}
        h2{font-size:12pt;font-weight:500;margin:16pt 0 4pt}
        .sub{color:#5F5F5F;margin:0}
        .note{color:#6B6B6B;font-size:8.5pt;font-weight:400;margin-left:6pt}
        table{width:100%;border-collapse:collapse}
        thead{display:table-header-group}
        tr{page-break-inside:avoid}
        th{font-weight:500;color:#6B6B6B;font-size:8.5pt;text-align:left;padding:3pt 4pt;border-bottom:1px solid #E4E4E4}
        td{padding:4pt;border-bottom:1px solid #F0F0F0}
        .n{text-align:right;white-space:nowrap}
        .stats{margin-top:12pt}
        .stats td{border:1px solid #E4E4E4;width:16.6%;vertical-align:top}
        .stats .l{color:#5F5F5F;font-size:8pt}
        .stats .v{font-size:13pt;font-weight:500}
        .gain{color:#15803D}.loss{color:#B42318}
        .curve{margin-top:6pt}
        """.trimIndent(),
    )
    append("</style></head><body>")
    append("<h1>").append(esc(doc.title)).append("</h1>")
    append("<p class=\"sub\">").append(esc(doc.period)).append(" · ").append(esc(doc.accounts)).append("</p>")
    append("<p class=\"sub\">").append(esc(doc.made)).append("</p>")
    append("<table class=\"stats\"><tr>")
    doc.stats.forEach { st ->
        append("<td><div class=\"l\">").append(esc(st.label)).append("</div><div class=\"v").append(cls(st.value)).append("\">")
            .append(esc(st.value.text)).append("</div></td>")
    }
    append("</tr></table>")
    curveSvg(doc.curve, doc.ifRules)?.let { svg ->
        append("<h2>").append(esc(doc.equity)).append("</h2>")
        append("<div class=\"curve\">").append(svg).append("</div>")
    }
    doc.tables.forEach { t ->
        append("<h2>").append(esc(t.title))
        t.note?.let { append("<span class=\"note\">").append(esc(it)).append("</span>") }
        append("</h2>")
        append("<table><thead><tr>")
        t.headers.forEachIndexed { i, h -> append(if (i == 0) "<th>" else "<th class=\"n\">").append(esc(h)).append("</th>") }
        append("</tr></thead><tbody>")
        if (t.rows.isEmpty()) append("<tr><td colspan=\"").append(t.headers.size).append("\">—</td></tr>")
        t.rows.forEach { row ->
            append("<tr>")
            row.forEachIndexed { i, c -> append("<td class=\"").append(if (i == 0) "" else "n").append(cls(c)).append("\">").append(esc(c.text)).append("</td>") }
            append("</tr>")
        }
        append("</tbody></table>")
    }
    append("</body></html>")
}
