package com.wisdomose.journalbuddy.ui.review

import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.data.sync.review
import com.wisdomose.journalbuddy.data.sync.trade
import com.wisdomose.journalbuddy.ui.calendar.CalendarTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

class ReviewFormTest {
    @Test fun `a stored review fills the form, blank text left out`() {
        val dto = review("2026-12-09").copy(planBias = "Long above 1.0790", wentWell = "  ", focus = 4, patience = 2, sleep = 9)
        val form = ReviewForm.of(dto)
        assertEquals("Long above 1.0790", form.text(ReviewText.Bias))
        assertEquals("", form.text(ReviewText.WentWell))
        assertEquals(4, form.score(ReviewScore.Focus))
        assertEquals(2, form.score(ReviewScore.Patience))
        // Out of 1–5: not a score.
        assertNull(form.score(ReviewScore.Sleep))
    }

    @Test fun `the PUT carries the whole review, blank text as none`() {
        val form = ReviewForm()
            .withText(ReviewText.WentWell, "Waited for the retest")
            .withText(ReviewText.WentWrong, "   ")
            .withScore(ReviewScore.Focus, 4)
        val put = form.toPut("2026-12-09T18:00:00.000Z")
        assertEquals("2026-12-09T18:00:00.000Z", put.clientUpdatedAt)
        assertEquals("Waited for the retest", put.wentWell)
        assertNull(put.wentWrong)
        assertNull(put.planBias)
        assertEquals(4L, put.focus)
        assertNull(put.sleep)
        assertNull(put.reviewedAt)
        assertEquals(form, ReviewForm.of(put).withText(ReviewText.WentWrong, "   "))
    }

    @Test fun `tapping the score already set clears it`() {
        val once = ReviewForm().withScore(ReviewScore.Patience, 3)
        assertEquals(3, once.score(ReviewScore.Patience))
        assertNull(once.withScore(ReviewScore.Patience, 3).score(ReviewScore.Patience))
        assertEquals(5, once.withScore(ReviewScore.Patience, 5).score(ReviewScore.Patience))
    }

    @Test fun `an empty form makes no review`() {
        assertTrue(ReviewForm().isEmpty)
        assertTrue(ReviewForm().withText(ReviewText.News, " ").isEmpty)
        assertFalse(ReviewForm().withScore(ReviewScore.Sleep, 1).isEmpty)
        assertFalse(ReviewForm(reviewedAt = "2026-12-09T18:00:00.000Z").isEmpty)
    }

    @Test fun `same content ignores blank versus missing text`() {
        assertTrue(ReviewForm().sameAs(ReviewForm().withText(ReviewText.Limits, "")))
        assertFalse(ReviewForm().sameAs(ReviewForm().withText(ReviewText.Limits, "3 trades")))
    }

    @Test fun `a review note lists what the phone had that the server's copy doesn't`() {
        val mine = ReviewForm().withText(ReviewText.WentWell, "Patient").withText(ReviewText.Bias, "Same").withScore(ReviewScore.Focus, 4)
        val server = ReviewForm().withText(ReviewText.Bias, "Same").withText(ReviewText.WentWrong, "Revenge trade").withScore(ReviewScore.Focus, 4)
        val diff = ReviewForm.differences(mine, server)
        assertEquals(listOf(ReviewText.WentWell to "Patient", ReviewText.WentWrong to ""), diff.text)
        assertTrue(diff.scores.isEmpty())
        assertEquals(listOf(ReviewScore.Sleep to 2), ReviewForm.differences(ReviewForm().withScore(ReviewScore.Sleep, 2), ReviewForm()).scores)
    }

    @Test fun `day totals count every trade and sum the R of closed ones`() {
        val trades = listOf(
            trade("a", realizedR = "1.1").copy(status = TradeDto.Status.closed),
            trade("b", realizedR = "-0.3").copy(status = TradeDto.Status.closed),
            trade("c", realizedR = "-2.0").copy(status = TradeDto.Status.closed),
            // An import without a stop: closed, no R.
            trade("d", realizedR = null).copy(status = TradeDto.Status.closed),
            trade("e"),
        )
        val t = DayTotals.of(trades)
        assertEquals(5, t.trades)
        assertEquals(4, t.closed)
        assertEquals(0, BigDecimal("-1.2").compareTo(t.netR))
        assertEquals(DayTotals(0, 0, BigDecimal.ZERO), DayTotals.of(emptyList()))
    }

    @Test fun `the first tap on a day selects it, the second opens its review`() {
        val d9 = LocalDate.parse("2026-12-09")
        val d10 = LocalDate.parse("2026-12-10")
        assertEquals(CalendarTap.Action.Select, CalendarTap.on(null, d9))
        assertEquals(CalendarTap.Action.Select, CalendarTap.on(d10, d9))
        assertEquals(CalendarTap.Action.OpenReview, CalendarTap.on(d9, d9))
    }

    @Test fun `today is selected in its own month only`() {
        val today = LocalDate.parse("2026-12-14")
        assertEquals(today, CalendarTap.initial(YearMonth.of(2026, 12), today))
        assertNull(CalendarTap.initial(YearMonth.of(2026, 11), today))
    }
}
