package com.wisdomose.journalbuddy.ui.compare

import com.wisdomose.journalbuddy.api.models.BestDto
import com.wisdomose.journalbuddy.api.models.ComparisonDto
import com.wisdomose.journalbuddy.api.models.ComparisonItemDto
import com.wisdomose.journalbuddy.api.models.LimitOverridesDto
import com.wisdomose.journalbuddy.api.models.LimitsDto
import com.wisdomose.journalbuddy.api.models.PlaybookStatsDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.VariantDto
import com.wisdomose.journalbuddy.ui.RangePreset
import com.wisdomose.journalbuddy.ui.components.lineChartBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CompareModelTest {
    private val stats = PlaybookStatsDto(trades = 6, openTrades = 0, wins = 3, losses = 3, breakeven = 0, winRate = "50.0", avgR = "1.10", netR = "6.60", rulesFollowedPct = "100.0")
    private val limits = LimitsDto(LimitsDto.RiskMode.pct, "0.5", "2", 2, 30)

    private fun variant(setup: String, key: String, status: VariantDto.Status, name: String = "Variant $key") = VariantDto(
        id = "$setup-v$key", setupId = setup, key = key, name = name, parentVariantId = null, status = status, decideAfterTrades = 20,
        overrides = LimitOverridesDto(null, null, null, null, null), limits = limits, ruleChanges = emptyList(), effectiveRules = emptyList(), stats = stats, version = 1,
    )

    private fun setup(id: String, name: String, variants: List<VariantDto>, archived: Boolean = false) = SetupDto(
        id = id, name = name, description = null, sessions = emptyList(), instrumentIds = emptyList(), archived = archived,
        limits = limits, rules = emptyList(), variants = variants, stats = stats, version = 1,
    )

    private val london = setup(
        "s1", "London breakout",
        listOf(variant("s1", "A", VariantDto.Status.main, "Base"), variant("s1", "B", VariantDto.Status.testing, "Tight stop"), variant("s1", "C", VariantDto.Status.retired)),
    )
    private val fade = setup("s2", "Range fade", listOf(variant("s2", "A", VariantDto.Status.main, "Base")))
    private val old = setup("s3", "Old", listOf(variant("s3", "A", VariantDto.Status.main)), archived = true)

    @Test fun `a pick is a setup or a variant ref`() {
        assertEquals("setup:s1", ComparePick("s1").ref)
        assertEquals("variant:v1", ComparePick("s1", "v1").ref)
        assertNull(ComparePick("s1").input.variantId)
        assertEquals("v1", ComparePick("s1", "v1").input.variantId)
    }

    @Test fun `picks go through a route argument and back`() {
        val picks = listOf(ComparePick("s1", "v1"), ComparePick("s2"))
        assertEquals("s1/v1,s2", ComparePick.encode(picks))
        assertEquals(picks, ComparePick.decode(ComparePick.encode(picks)))
        assertEquals(emptyList<ComparePick>(), ComparePick.decode(""))
        // Repeats are dropped and no more than four are kept.
        assertEquals(4, ComparePick.decode("a,a,b,c,d,e").size)
    }

    @Test fun `toggling adds in order, removes, and stops at four`() {
        val a = ComparePick("a")
        val b = ComparePick("b")
        assertEquals(listOf(a, b), toggle(listOf(a), b))
        assertEquals(listOf(b), toggle(listOf(a, b), a))
        val four = listOf(a, b, ComparePick("c"), ComparePick("d"))
        assertEquals(four, toggle(four, ComparePick("e")))
    }

    @Test fun `the setup screen opens with its live variants, main first, or none when there is one`() {
        assertEquals(listOf(ComparePick("s1", "s1-vA"), ComparePick("s1", "s1-vB")), picksForSetup(london))
        assertTrue(picksForSetup(fade).isEmpty())
    }

    @Test fun `the sheet groups setups with variants and lists the rest, archived left out`() {
        val (groups, single) = pickGroups(listOf(fade, london, old))
        assertEquals(listOf("s1"), groups.map { it.setup.id })
        assertEquals(listOf("A", "B"), groups.single().variants.map { it.key })
        assertEquals(listOf("s2"), single.map { it.id })
        // The setup Compare was opened from leads.
        val two = setup("s4", "Trend pullback", listOf(variant("s4", "A", VariantDto.Status.main), variant("s4", "B", VariantDto.Status.testing)))
        assertEquals(listOf("s4", "s1"), pickGroups(listOf(london, two), first = "s4").first.map { it.setup.id })
    }

    @Test fun `names come from the phone's setups, with the setup in front when two share one`() {
        val setups = listOf(london, fade)
        val names = listOf(ComparePick("s1", "s1-vA"), ComparePick("s1", "s1-vB"), ComparePick("s2")).map { pickName(it, setups) }
        assertEquals(listOf("Base", "Tight stop", "Range fade"), labels(names))
        val clash = listOf(ComparePick("s1", "s1-vA"), ComparePick("s2", "s2-vA")).map { pickName(it, setups) }
        assertEquals(listOf("London breakout · Base", "Range fade · Base"), labels(clash))
        assertNull(pickName(ComparePick("gone"), setups))
        assertEquals(listOf("—"), labels(listOf(null)))
    }

    @Test fun `best reads the server's marks per metric`() {
        val best = BestDto(winRate = listOf("a"), avgR = listOf("b"), netR = listOf("a", "b"), profitFactor = emptyList(), worstDipR = listOf("b"), rulesFollowedPct = emptyList())
        assertTrue(isBest(best, Metric.WinRate, "a"))
        assertFalse(isBest(best, Metric.AvgR, "a"))
        assertTrue(isBest(best, Metric.Net, "b"))
        assertFalse(isBest(best, Metric.Trades, "a"))
        assertFalse(isBest(best, Metric.BestSession, "a"))
    }

    @Test fun `profit factor shows infinity when nothing lost`() {
        assertEquals("2.8", profitFactorText("2.80", "5.00", 4))
        assertEquals("3.25", profitFactorText("3.25", "5.00", 4))
        assertEquals("∞", profitFactorText(null, "3.00", 2))
        assertEquals("—", profitFactorText(null, "0.00", 2))
        assertEquals("—", profitFactorText(null, "0.00", 0))
    }

    @Test fun `chart lines start at zero on one scale`() {
        assertEquals(listOf(listOf(1f, -0.5f)), chartLines(listOf(listOf("1.00", "-0.50"))))
        assertEquals(-1f to 3f, lineChartBounds(listOf(listOf(1f, 3f), listOf(-1f))))
        assertEquals(0f to 2f, lineChartBounds(listOf(listOf(2f))))
        // Nothing but zero still gives the chart a span.
        assertEquals(-1f to 1f, lineChartBounds(listOf(emptyList())))
    }

    @Test fun `a saved view's period becomes a preset again when it is one today`() {
        val today = LocalDate.of(2026, 12, 18)
        fun view(from: String?, to: String?) = ComparisonDto("id", "View", listOf(ComparisonItemDto("s1", null, "setup:s1")), from, to, "2026-12-01T00:00:00Z", 1)
        assertEquals(RangePreset.Last90Days, savedRange(view(today.minusDays(89).toString(), today.toString()), today).preset)
        val fixed = savedRange(view("2026-01-01", "2026-02-01"), today)
        assertNull(fixed.preset)
        assertEquals(LocalDate.of(2026, 1, 1), fixed.from)
        val open = savedRange(view(null, null), today)
        assertNull(open.from); assertNull(open.to); assertNull(open.preset)
        assertEquals(listOf(ComparePick("s1")), ComparePick.of(view(null, null)))
    }

    @Test fun `shared rule numbers are listed in order`() {
        assertEquals("1, 2, 3, 5", ruleNumbers(listOf(5, 1, 3, 2)))
    }
}
