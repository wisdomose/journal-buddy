package com.wisdomose.journalbuddy.ui.reports

import com.wisdomose.journalbuddy.api.models.ReportIncludeDto
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The sections a report can hold besides its summary (`include` on `POST /reports`). */
data class ReportInclude(val breakdowns: Boolean = true, val mistakes: Boolean = true, val days: Boolean = true, val trades: Boolean = true) {
    val dto: ReportIncludeDto get() = ReportIncludeDto(breakdowns = breakdowns, mistakes = mistakes, days = days, trades = trades)

    companion object {
        /** What a saved report holds; a field the server left out is in it (its default). */
        fun of(dto: ReportIncludeDto) = ReportInclude(dto.breakdowns != false, dto.mistakes != false, dto.days != false, dto.trades != false)
    }
}

/** The new-report form. [accountIds] empty: every account. [nameEdited]: typed by hand, so the period no longer names it. */
data class ReportForm(
    val name: String,
    val from: LocalDate,
    val to: LocalDate,
    val accountIds: Set<String> = emptySet(),
    val include: ReportInclude = ReportInclude(),
    val nameEdited: Boolean = false,
) {
    val canCreate: Boolean get() = name.isNotBlank() && name.trim().length <= MAX_NAME && !to.isBefore(from)

    /** A new period; the name follows it until typed over. */
    fun withPeriod(from: LocalDate, to: LocalDate, today: LocalDate): ReportForm =
        copy(from = from, to = to, name = if (nameEdited) name else periodName(from, to, today).orEmpty())

    fun withName(value: String): ReportForm = copy(name = value, nameEdited = true)

    companion object {
        /** The server's limit on a name. */
        const val MAX_NAME = 120

        /** This month so far, named after it ("December 2026"), as the monthly reports are. */
        fun initial(today: LocalDate): ReportForm {
            val from = today.withDayOfMonth(1)
            return ReportForm(periodName(from, today, today).orEmpty(), from, today)
        }
    }
}

private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)
private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.UK)
private val DAY_MONTH_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
private val MONTH_SHORT_YEAR = DateTimeFormatter.ofPattern("MMM yyyy", Locale.UK)

/**
 * A month's name ("December 2026") when the period is one month: from its 1st to its last day, or to
 * [today] while that month is still running. Null for any other period.
 */
fun periodName(from: LocalDate, to: LocalDate, today: LocalDate): String? {
    if (from.dayOfMonth != 1 || YearMonth.from(from) != YearMonth.from(to)) return null
    val whole = to == YearMonth.from(to).atEndOfMonth() || to == today
    return if (whole) MONTH_YEAR.format(from) else null
}

/** "1–31 Dec 2026", "2 Nov – 4 Dec 2026", "30 Dec 2025 – 4 Jan 2026", "3 Dec 2026". */
fun periodText(from: LocalDate, to: LocalDate): String = when {
    from == to -> DAY_MONTH_YEAR.format(from)
    YearMonth.from(from) == YearMonth.from(to) -> "${from.dayOfMonth}–${to.dayOfMonth} ${MONTH_SHORT_YEAR.format(to)}"
    from.year == to.year -> "${DAY_MONTH.format(from)} – ${DAY_MONTH_YEAR.format(to)}"
    else -> "${DAY_MONTH_YEAR.format(from)} – ${DAY_MONTH_YEAR.format(to)}"
}

fun periodText(from: String, to: String): String {
    val f = runCatching { LocalDate.parse(from) }.getOrNull() ?: return "$from – $to"
    val t = runCatching { LocalDate.parse(to) }.getOrNull() ?: return "$from – $to"
    return periodText(f, t)
}

/**
 * The CSV's file name, as the server names it in Content-Disposition: letters, digits, spaces, dots and
 * dashes from the report's name, "report" when nothing is left.
 */
fun csvFileName(name: String): String {
    val clean = name.replace(Regex("[^\\p{L}\\p{N} ._-]+"), " ").replace(Regex("\\s+"), " ").trim()
    return "${clean.ifEmpty { "report" }}.csv"
}

/** The print job's name, which "Save as PDF" names the file after: the CSV's without `.csv`. */
fun pdfJobName(name: String): String = csvFileName(name).removeSuffix(".csv")

/** The latest report gets the big card; the rest are listed under it. Latest period first, as the server sends them. */
fun <T> splitLatest(reports: List<T>): Pair<T?, List<T>> = reports.firstOrNull() to reports.drop(1)
