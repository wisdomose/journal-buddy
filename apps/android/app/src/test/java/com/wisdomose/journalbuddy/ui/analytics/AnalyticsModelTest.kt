package com.wisdomose.journalbuddy.ui.analytics

import com.wisdomose.journalbuddy.api.models.AmountsDto
import com.wisdomose.journalbuddy.api.models.BinDto
import com.wisdomose.journalbuddy.api.models.BreakdownGroupDto
import com.wisdomose.journalbuddy.api.models.DistributionDto
import com.wisdomose.journalbuddy.api.models.MistakeTagDto
import com.wisdomose.journalbuddy.api.models.MistakesDto
import com.wisdomose.journalbuddy.api.models.RuleBreakCostDto
import com.wisdomose.journalbuddy.api.models.SettingsDto
import com.wisdomose.journalbuddy.api.models.SkippedRuleDto
import com.wisdomose.journalbuddy.api.models.UnitsDto
import com.wisdomose.journalbuddy.ui.RangePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class AnalyticsModelTest {
    private fun amounts(r: String, money: String = "0", pips: String = "0") = AmountsDto(r = r, money = money, pips = pips, unconvertedTrades = 0)

    private fun group(key: String, trades: Long, avgR: String?, net: AmountsDto, name: String? = null) = BreakdownGroupDto(
        trades = trades, wins = 0, losses = 0, breakeven = 0, winRate = null, avgR = avgR, profitFactor = null,
        net = net, key = key, name = name, setupName = null, variantKey = null,
    )

    private val units = UnitsDto(UnitsDto.DisplayUnit.r, "USD")

    @Test fun `the display unit comes from settings, R when unknown`() {
        assertEquals(ResultUnit.Money, ResultUnit.of(SettingsDto.DisplayUnit.money))
        assertEquals(ResultUnit.Pips, ResultUnit.of(SettingsDto.DisplayUnit.pips))
        assertEquals(ResultUnit.R, ResultUnit.of(SettingsDto.DisplayUnit.unknown_default_open_api))
        assertEquals(ResultUnit.R, ResultUnit.of(null as SettingsDto.DisplayUnit?))
        assertEquals(ResultUnit.Money, ResultUnit.of(UnitsDto.DisplayUnit.money))
    }

    @Test fun `amounts read in the chosen unit and format with signs`() {
        val a = amounts("1.50", "312.40", "-42.0")
        assertEquals("+1.5R", formatAmount(a.of(ResultUnit.R), ResultUnit.R, "USD"))
        assertEquals("+\$312", formatAmount(a.of(ResultUnit.Money), ResultUnit.Money, "USD"))
        assertEquals("−42", formatAmount(a.of(ResultUnit.Pips), ResultUnit.Pips, "USD"))
        assertEquals("+12.5", formatAmount(BigDecimal("12.50"), ResultUnit.Pips, "USD"))
        assertEquals("0", formatAmount(BigDecimal("0.0"), ResultUnit.Pips, "USD"))
        assertEquals("—", formatAmount(null, ResultUnit.Pips, "USD"))
    }

    @Test fun `a preset range moves with the day and keeps its key`() {
        val today = LocalDate.of(2026, 12, 17)
        val r = AnalyticsRange.Default
        assertEquals("last90", r.key)
        assertEquals(LocalDate.of(2026, 9, 19) to today, r.days(today))
        assertEquals(LocalDate.of(2026, 9, 20) to today.plusDays(1), r.days(today.plusDays(1)))
    }

    @Test fun `picked days that match a preset become that preset`() {
        val today = LocalDate.of(2026, 12, 17) // a Thursday
        assertEquals(RangePreset.ThisWeek, AnalyticsRange.picked(LocalDate.of(2026, 12, 14), today, today).preset)
        assertEquals(RangePreset.ThisMonth, AnalyticsRange.picked(LocalDate.of(2026, 12, 1), today, today).preset)
        assertEquals(RangePreset.ThisYear, AnalyticsRange.picked(LocalDate.of(2026, 1, 1), today, today).preset)
        val custom = AnalyticsRange.picked(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 30), today)
        assertNull(custom.preset)
        assertEquals("2026-11-02_2026-11-30", custom.key)
        assertEquals(LocalDate.of(2026, 11, 2) to LocalDate.of(2026, 11, 30), custom.days(today))
        assertEquals("start_now", AnalyticsRange.picked(null, null, today).key)
    }

    @Test fun `bars show average R in R, sized against the largest`() {
        val bars = breakdownBars(
            listOf(
                group("asia", 21, "0.1", amounts("2.1")),
                group("london", 84, "0.6", amounts("50.4")),
                group("overlap", 0, null, amounts("0")),
                group("new_york", 52, "-0.3", amounts("-15.6")),
            ),
            ResultUnit.R,
        )
        assertEquals(listOf("asia", "london", "overlap", "new_york"), bars.map { it.key })
        assertEquals(0, BigDecimal("0.6").compareTo(bars[1].value))
        assertEquals(1f, bars[1].fraction, 0.0001f)
        assertEquals(0.5f, bars[3].fraction, 0.0001f)
        assertNull(bars[2].value)
        assertEquals(0f, bars[2].fraction, 0f)
    }

    @Test fun `bars show net in money, empty groups empty`() {
        val bars = breakdownBars(
            listOf(group("1", 3, "1.0", amounts("3", money = "300")), group("2", 0, null, amounts("0", money = "0")), group("3", 2, "-1", amounts("-2", money = "-150"))),
            ResultUnit.Money,
        )
        assertEquals(0, BigDecimal("300").compareTo(bars[0].value))
        assertNull(bars[1].value)
        assertEquals(0.5f, bars[2].fraction, 0.0001f)
    }

    @Test fun `bars with nothing but zero have no length`() {
        val bars = breakdownBars(listOf(group("london", 2, "0", amounts("0"))), ResultUnit.R)
        assertEquals(0f, bars.single().fraction, 0f)
    }

    @Test fun `histogram columns scale to the tallest and keep empty bins`() {
        val d = DistributionDto(width = "1", trades = 7, withoutR = 0, bins = listOf(BinDto("-2", 1), BinDto("-1", 4), BinDto("0", 0), BinDto("1", 2)))
        val cols = histogram(d)
        assertEquals(listOf(-1, -1, 0, 1), cols.map { it.sign })
        assertEquals(listOf(0.25f, 1f, 0f, 0.5f), cols.map { it.fraction })
        assertTrue(histogram(DistributionDto("1", 0, 0, emptyList())).isEmpty())
    }

    @Test fun `bin labels name the lower edge`() {
        assertEquals("−2R", binLabel(BigDecimal("-2")))
        assertEquals("0", binLabel(BigDecimal("0.00")))
        assertEquals("+1R", binLabel(BigDecimal("1.00")))
        assertEquals("+0.5R", binLabel(BigDecimal("0.50")))
    }

    @Test fun `labels thin out past nine columns`() {
        assertEquals(1, labelEvery(7))
        assertEquals(1, labelEvery(9))
        assertEquals(2, labelEvery(10))
        assertEquals(3, labelEvery(20))
    }

    @Test fun `mistakes merge costliest first, without the unchecked-rule break`() {
        val m = MistakesDto(
            units = units,
            tags = listOf(MistakeTagDto("t1", "Moved stop", 5, amounts("-4.2")), MistakeTagDto("t2", "Entered early", 6, amounts("-2.0"))),
            ruleBreaks = listOf(
                RuleBreakCostDto(RuleBreakCostDto.Kind.unchecked_rule, 4, amounts("-9")),
                RuleBreakCostDto(RuleBreakCostDto.Kind.in_cooloff, 2, amounts("-3.1")),
            ),
            skippedRules = listOf(SkippedRuleDto("s1", "London breakout", SkippedRuleDto.Kind.entry, "Enter on the retest", 1, amounts("0.5"))),
        )
        val rows = mistakeRows(m, ResultUnit.R)
        assertEquals(
            listOf(
                MistakeName.Tag("Moved stop"),
                MistakeName.Break(RuleBreakCostDto.Kind.in_cooloff),
                MistakeName.Tag("Entered early"),
                MistakeName.Rule("Enter on the retest", "London breakout"),
            ),
            rows.map { it.name },
        )
        assertEquals(listOf(5L, 2L, 6L, 1L), rows.map { it.trades })
    }
}
