package com.wisdomose.journalbuddy.ui.reports

import com.wisdomose.journalbuddy.api.models.ReportIncludeDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReportModelTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val today = d("2026-12-18")

    @Test fun aWholeMonthIsNamedAfterIt() {
        assertEquals("November 2026", periodName(d("2026-11-01"), d("2026-11-30"), today))
        // The running month counts as whole up to today.
        assertEquals("December 2026", periodName(d("2026-12-01"), today, today))
    }

    @Test fun anyOtherPeriodHasNoName() {
        assertNull(periodName(d("2026-11-02"), d("2026-11-30"), today))
        assertNull(periodName(d("2026-11-01"), d("2026-11-29"), today))
        assertNull(periodName(d("2026-11-01"), d("2026-12-01"), today))
        assertNull(periodName(d("2026-12-01"), d("2026-12-17"), today))
    }

    @Test fun periodsReadShortestFirst() {
        assertEquals("1–31 Dec 2026", periodText(d("2026-12-01"), d("2026-12-31")))
        assertEquals("2 Nov – 4 Dec 2026", periodText(d("2026-11-02"), d("2026-12-04")))
        assertEquals("30 Dec 2025 – 4 Jan 2026", periodText(d("2025-12-30"), d("2026-01-04")))
        assertEquals("3 Dec 2026", periodText(d("2026-12-03"), d("2026-12-03")))
        assertEquals("1–31 Dec 2026", periodText("2026-12-01", "2026-12-31"))
        assertEquals("x – y", periodText("x", "y"))
    }

    @Test fun fileNamesKeepWhatTheServerKeeps() {
        assertEquals("November 2026.csv", csvFileName("November 2026"))
        assertEquals("FTMO challenge phase 1.csv", csvFileName("FTMO challenge · phase 1"))
        assertEquals("a b.csv", csvFileName("  a/\\:b  "))
        assertEquals("Résumé_1-2.csv", csvFileName("Résumé_1-2"))
        assertEquals("report.csv", csvFileName("···"))
        assertEquals("November 2026", pdfJobName("November 2026"))
    }

    @Test fun theFormStartsWithThisMonthSoFar() {
        val f = ReportForm.initial(today)
        assertEquals(d("2026-12-01"), f.from)
        assertEquals(today, f.to)
        assertEquals("December 2026", f.name)
        assertTrue(f.accountIds.isEmpty())
        assertEquals(ReportInclude(), f.include)
        assertTrue(f.canCreate)
    }

    @Test fun theNameFollowsThePeriodUntilTyped() {
        val f = ReportForm.initial(today)
        val last = f.withPeriod(d("2026-11-01"), d("2026-11-30"), today)
        assertEquals("November 2026", last.name)
        // A period that isn't a month has no name to give; the form waits for one.
        val odd = f.withPeriod(d("2026-11-03"), d("2026-11-20"), today)
        assertEquals("", odd.name)
        assertFalse(odd.canCreate)
        val typed = odd.withName("Prop phase 1").withPeriod(d("2026-10-01"), d("2026-10-31"), today)
        assertEquals("Prop phase 1", typed.name)
        assertTrue(typed.canCreate)
    }

    @Test fun aNameMustFitAndThePeriodRunForward() {
        val f = ReportForm.initial(today)
        assertFalse(f.withName("   ").canCreate)
        assertFalse(f.withName("x".repeat(ReportForm.MAX_NAME + 1)).canCreate)
        assertTrue(f.withName("x".repeat(ReportForm.MAX_NAME)).canCreate)
        assertFalse(f.copy(from = d("2026-12-10"), to = d("2026-12-09")).canCreate)
    }

    @Test fun includeGoesToTheServerWhole() {
        val dto = ReportInclude(breakdowns = false, trades = false).dto
        assertEquals(ReportIncludeDto(breakdowns = false, mistakes = true, days = true, trades = false), dto)
        // A section the server left out is in the report (its default).
        assertEquals(ReportInclude(mistakes = false), ReportInclude.of(ReportIncludeDto(breakdowns = null, mistakes = false, days = null, trades = true)))
    }

    @Test fun theFirstReportIsTheLatest() {
        assertEquals("a" to listOf("b", "c"), splitLatest(listOf("a", "b", "c")))
        assertEquals(null to emptyList<String>(), splitLatest(emptyList<String>()))
    }
}
