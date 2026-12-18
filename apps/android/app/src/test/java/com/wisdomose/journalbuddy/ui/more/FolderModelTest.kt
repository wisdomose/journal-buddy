package com.wisdomose.journalbuddy.ui.more

import com.wisdomose.journalbuddy.api.models.LimitOverridesDto
import com.wisdomose.journalbuddy.api.models.LimitsDto
import com.wisdomose.journalbuddy.api.models.PlaybookStatsDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.TradeDto
import com.wisdomose.journalbuddy.api.models.TradeFilterDto
import com.wisdomose.journalbuddy.api.models.TradeTagDto
import com.wisdomose.journalbuddy.api.models.VariantDto
import com.wisdomose.journalbuddy.data.api.JbJson
import com.wisdomose.journalbuddy.data.db.SyncState
import com.wisdomose.journalbuddy.data.db.TradeEntity
import com.wisdomose.journalbuddy.data.db.toEntity
import com.wisdomose.journalbuddy.data.sync.trade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FolderModelTest {
    private val today = LocalDate.parse("2026-12-15")

    private fun entity(
        id: String = "t",
        day: String = "2026-12-15",
        closed: Boolean = true,
        r: String? = "1.00",
        net: String? = null,
        session: TradeDto.Session = TradeDto.Session.london,
        tags: List<String> = emptyList(),
        broken: Boolean = false,
        setupId: String? = null,
        variantId: String? = null,
        accountId: String = "acc",
    ): TradeEntity = trade(id, realizedR = r).copy(
        tradingDay = day,
        status = if (closed) TradeDto.Status.closed else TradeDto.Status.open,
        netPnl = net,
        session = session,
        tags = tags.map { TradeTagDto(it, TradeTagDto.Kind.mistake, it) },
        setupId = setupId,
        variantId = variantId,
        accountId = accountId,
    ).toEntity(SyncState.Synced, localOnly = false).copy(ruleBroken = broken)

    @Test fun `an empty filter sends nothing and matches every trade`() {
        val dto = FolderFilter().toDto()
        assertEquals("{}", JbJson.encodeToString(TradeFilterDto.serializer(), dto))
        assertTrue(FolderFilter().matches(entity(closed = false, r = null), today))
    }

    @Test fun `a filter goes to the server and back unchanged`() {
        val f = FolderFilter(
            accountIds = setOf("a2", "a1"), instrumentIds = setOf("eurusd"), sessions = setOf(TradeDto.Session.new_york, TradeDto.Session.london),
            setupIds = setOf("s1"), variantIds = setOf("s1-vB"), tagIds = setOf("moved-stop"), result = TradeFilterDto.Result.loss,
            rules = RuleFilter.Followed, lastDays = 90,
        )
        val dto = f.toDto()
        assertEquals(listOf("a1", "a2"), dto.accountIds)
        assertEquals(listOf(TradeFilterDto.Sessions.london, TradeFilterDto.Sessions.new_york), dto.sessions)
        assertEquals(false, dto.ruleBroken)
        assertEquals(90L, dto.lastDays)
        val back = JbJson.decodeFromString(TradeFilterDto.serializer(), JbJson.encodeToString(TradeFilterDto.serializer(), dto))
        assertEquals(f, FolderFilter.of(back))
    }

    @Test fun `results read the sign of R, else of net P&L, closed trades only`() {
        val wins = FolderFilter(result = TradeFilterDto.Result.win)
        assertTrue(wins.matches(entity(r = "2.00"), today))
        assertFalse(wins.matches(entity(r = "-1.00"), today))
        assertTrue(wins.matches(entity(r = null, net = "120.00"), today))
        assertFalse(wins.matches(entity(closed = false, r = null), today))
        assertTrue(FolderFilter(result = TradeFilterDto.Result.breakeven).matches(entity(r = "0.00"), today))
        assertTrue(FolderFilter(result = TradeFilterDto.Result.loss).matches(entity(r = "-0.40"), today))
        assertTrue(FolderFilter(result = TradeFilterDto.Result.open).matches(entity(closed = false, r = null), today))
        assertFalse(FolderFilter(result = TradeFilterDto.Result.open).matches(entity(), today))
    }

    @Test fun `rules broken or followed`() {
        assertTrue(FolderFilter(rules = RuleFilter.Broken).matches(entity(broken = true), today))
        assertFalse(FolderFilter(rules = RuleFilter.Broken).matches(entity(), today))
        assertTrue(FolderFilter(rules = RuleFilter.Followed).matches(entity(), today))
        assertFalse(FolderFilter(rules = RuleFilter.Followed).matches(entity(broken = true), today))
    }

    @Test fun `last N days counts today as one of them`() {
        val week = FolderFilter(lastDays = 7)
        assertTrue(week.matches(entity(day = "2026-12-15"), today))
        assertTrue(week.matches(entity(day = "2026-12-09"), today))
        assertFalse(week.matches(entity(day = "2026-12-08"), today))
    }

    @Test fun `fields combine with AND, values within one with OR`() {
        val f = FolderFilter(sessions = setOf(TradeDto.Session.london, TradeDto.Session.asia), tagIds = setOf("fomo", "late"), accountIds = setOf("acc"))
        assertTrue(f.matches(entity(tags = listOf("late")), today))
        assertFalse(f.matches(entity(tags = listOf("other")), today))
        assertFalse(f.matches(entity(tags = listOf("late"), session = TradeDto.Session.new_york), today))
        assertFalse(f.matches(entity(tags = listOf("late"), accountId = "other"), today))
    }

    @Test fun `letting a setup go drops its variants`() {
        val stats = PlaybookStatsDto(trades = 0, openTrades = 0, wins = 0, losses = 0, breakeven = 0, winRate = null, avgR = null, netR = "0", rulesFollowedPct = null)
        val limits = LimitsDto(LimitsDto.RiskMode.pct, "0.5", null, null, null)
        fun variant(setup: String, key: String) = VariantDto(
            id = "$setup-v$key", setupId = setup, key = key, name = key, parentVariantId = null, status = VariantDto.Status.testing, decideAfterTrades = 20,
            overrides = LimitOverridesDto(null, null, null, null, null), limits = limits, ruleChanges = emptyList(), effectiveRules = emptyList(), stats = stats, version = 1,
        )
        fun setup(id: String) = SetupDto(
            id = id, name = id, description = null, sessions = emptyList(), instrumentIds = emptyList(), archived = false,
            limits = limits, rules = emptyList(), variants = listOf(variant(id, "A"), variant(id, "B")), stats = stats, version = 1,
        )
        val setups = listOf(setup("s1"), setup("s2"))
        val f = FolderFilter(setupIds = setOf("s1", "s2"), variantIds = setOf("s1-vB", "s2-vA"))
        val after = f.toggleSetup("s1", setups)
        assertEquals(setOf("s2"), after.setupIds)
        assertEquals(setOf("s2-vA"), after.variantIds)
        assertEquals(setOf("s2", "s1"), after.toggleSetup("s1", setups).setupIds)
        assertTrue(f.matches(entity(setupId = "s2", variantId = "s2-vA"), today))
        assertFalse(f.matches(entity(setupId = "s2", variantId = "s2-vB"), today))
    }

    @Test fun `a folder moves one place, not past either end`() {
        val ids = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), moveFolder(ids, "b", up = true))
        assertEquals(listOf("a", "c", "b"), moveFolder(ids, "b", up = false))
        assertNull(moveFolder(ids, "a", up = true))
        assertNull(moveFolder(ids, "c", up = false))
        assertNull(moveFolder(ids, "x", up = true))
    }
}
