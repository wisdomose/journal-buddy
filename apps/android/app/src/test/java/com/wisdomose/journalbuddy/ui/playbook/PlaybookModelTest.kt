package com.wisdomose.journalbuddy.ui.playbook

import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.LimitOverridesDto
import com.wisdomose.journalbuddy.api.models.LimitsDto
import com.wisdomose.journalbuddy.api.models.PlaybookStatsDto
import com.wisdomose.journalbuddy.api.models.RuleChangeDto
import com.wisdomose.journalbuddy.api.models.RuleChangeInput
import com.wisdomose.journalbuddy.api.models.RuleDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.VariantDto
import com.wisdomose.journalbuddy.data.api.JbJson
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class PlaybookModelTest {
    private fun rule(id: String, position: Long, skip: Boolean = false, text: String = "rule $id") =
        RuleDto(id = id, kind = if (skip) RuleDto.Kind.skip else RuleDto.Kind.entry, text = text, position = position, version = 1)

    private fun change(id: String, action: RuleChangeDto.Action, setupRuleId: String? = null, text: String? = null, position: Long? = null, skip: Boolean? = null) =
        RuleChangeDto(id = id, setupRuleId = setupRuleId, action = action, kind = skip?.let { if (it) RuleChangeDto.Kind.skip else RuleChangeDto.Kind.entry }, text = text, position = position)

    private val stats = PlaybookStatsDto(trades = 6, openTrades = 0, wins = 3, losses = 3, breakeven = 0, winRate = "50.0", avgR = "1.10", netR = "6.60", rulesFollowedPct = "100.0")
    private val setupLimits = LimitsDto(LimitsDto.RiskMode.pct, "0.5", "2", 2, 30)
    private val noOverrides = LimitOverridesDto(null, null, null, null, null)

    private fun variant(key: String, status: VariantDto.Status, overrides: LimitOverridesDto = noOverrides, decideAfter: Long = 20) = VariantDto(
        id = "v$key", setupId = "s", key = key, name = "Variant $key", parentVariantId = null, status = status, decideAfterTrades = decideAfter,
        overrides = overrides, limits = setupLimits, ruleChanges = emptyList(), effectiveRules = emptyList(), stats = stats, version = 1,
    )

    private fun setup(variants: List<VariantDto>) = SetupDto(
        id = "s", name = "London breakout", description = null, sessions = emptyList(), instrumentIds = emptyList(), archived = false,
        limits = setupLimits, rules = emptyList(), variants = variants, stats = stats, version = 1,
    )

    @Test fun `a setup's limits read as values, missing ones as none`() {
        assertEquals(LimitValue(RiskKind.Pct, BigDecimal("0.5")), Limits.of(setupLimits, LimitField.Risk))
        assertEquals(LimitValue(null, BigDecimal("2")), Limits.of(setupLimits, LimitField.DailyLoss))
        assertEquals(LimitValue(null, BigDecimal(30)), Limits.of(setupLimits, LimitField.Cooloff))
        assertNull(Limits.of(LimitsDto(LimitsDto.RiskMode.amount, "150", null, null, null), LimitField.MaxTrades))
        assertEquals(RiskKind.Amount, Limits.of(LimitsDto(LimitsDto.RiskMode.amount, "150", null, null, null), LimitField.Risk)!!.kind)
    }

    @Test fun `a variant's risk override needs mode and value together`() {
        assertNull(Limits.override(noOverrides, LimitField.Risk))
        assertNull(Limits.override(LimitOverridesDto(LimitOverridesDto.RiskMode.amount, null, null, null, null), LimitField.Risk))
        assertEquals(LimitValue(RiskKind.Amount, BigDecimal(150)), Limits.override(LimitOverridesDto(LimitOverridesDto.RiskMode.amount, "150", null, null, null), LimitField.Risk))
    }

    @Test fun `overrides are listed for live variants only`() {
        val own = LimitOverridesDto(LimitOverridesDto.RiskMode.amount, "150", null, 3, null)
        val s = setup(listOf(variant("A", VariantDto.Status.main), variant("B", VariantDto.Status.testing, own), variant("C", VariantDto.Status.retired, own)))
        assertEquals(listOf("B"), Limits.overridesOf(s, LimitField.Risk).map { it.first.key })
        assertEquals(listOf("B"), Limits.overridesOf(s, LimitField.MaxTrades).map { it.first.key })
        assertTrue(Limits.overridesOf(s, LimitField.Cooloff).isEmpty())
    }

    @Test fun `limit bodies send mode and value together, and null to clear`() {
        fun json(o: JsonObject) = JbJson.encodeToString(JsonObject.serializer(), o)
        assertEquals("""{"riskMode":"amount","riskValue":"150"}""", json(Limits.body(LimitField.Risk, LimitValue(RiskKind.Amount, BigDecimal("150.00")))))
        assertEquals("""{"riskMode":null,"riskValue":null}""", json(Limits.body(LimitField.Risk, null)))
        assertEquals("""{"dailyLossStopR":"2.5"}""", json(Limits.body(LimitField.DailyLoss, LimitValue(null, BigDecimal("2.50")))))
        assertEquals("""{"maxTradesPerDay":3}""", json(Limits.body(LimitField.MaxTrades, LimitValue(null, BigDecimal(3)))))
        assertEquals("""{"cooloffMinutes":null}""", json(Limits.body(LimitField.Cooloff, null)))
    }

    @Test fun `values are checked as the API checks them`() {
        assertTrue(Limits.valid(LimitField.Risk, BigDecimal("0.5")))
        assertFalse(Limits.valid(LimitField.Risk, BigDecimal.ZERO))
        assertFalse(Limits.valid(LimitField.Risk, null))
        assertTrue(Limits.valid(LimitField.DailyLoss, BigDecimal("2.25")))
        assertFalse(Limits.valid(LimitField.DailyLoss, BigDecimal("2.255")))
        assertTrue(Limits.valid(LimitField.MaxTrades, BigDecimal("2.0")))
        assertFalse(Limits.valid(LimitField.MaxTrades, BigDecimal("2.5")))
        assertFalse(Limits.valid(LimitField.MaxTrades, BigDecimal(1001)))
        assertFalse(Limits.valid(LimitField.Cooloff, BigDecimal(-5)))
    }

    @Test fun `steps go up and down and never below one step`() {
        assertEquals("0.55", Limits.stepped(LimitField.Risk, RiskKind.Pct, BigDecimal("0.5"), up = true).toPlainString())
        assertEquals("0.05", Limits.stepped(LimitField.Risk, RiskKind.Pct, BigDecimal("0.05"), up = false).toPlainString())
        assertEquals("160", Limits.stepped(LimitField.Risk, RiskKind.Amount, BigDecimal(150), up = true).toPlainString())
        assertEquals("1", Limits.stepped(LimitField.MaxTrades, null, null, up = true).toPlainString())
        assertEquals("1.5", Limits.stepped(LimitField.DailyLoss, null, BigDecimal(2), up = false).toPlainString())
    }

    @Test fun `fixed amounts show in the one currency every active account uses`() {
        fun account(ccy: String, archived: Boolean = false) = AccountDto(
            id = ccy, name = ccy, broker = null, platform = null, accountCurrency = ccy, source = AccountDto.Source.manual,
            startingBalance = "0", archived = archived, equity = "0", closedNet = "0", deposits = "0", withdrawals = "0",
            closedTrades = 0, openTrades = 0, createdAt = "2026-12-01T00:00:00Z", version = 1,
        )
        assertEquals("USD", Limits.sharedCurrency(listOf(account("USD"), account("EUR", archived = true))))
        assertNull(Limits.sharedCurrency(listOf(account("USD"), account("EUR"))))
        assertNull(Limits.sharedCurrency(emptyList()))
    }

    @Test fun `a variant's rules show replaced, removed and added ones in the server's order`() {
        val rules = listOf(rule("r1", 1), rule("r2", 2), rule("r3", 3, skip = true))
        val changes = listOf(
            change("c1", RuleChangeDto.Action.replace, "r2", text = "Stop under the retest candle"),
            change("c2", RuleChangeDto.Action.remove, "r1"),
            change("c3", RuleChangeDto.Action.add, text = "Only after 08:00", position = 2, skip = false),
        )
        val rows = variantRuleRows(rules, changes)
        assertEquals(listOf("r1", "r2", null, "r3"), rows.map { it.setupRuleId })
        assertEquals(listOf(RuleState.Removed, RuleState.Changed, RuleState.Added, RuleState.Base), rows.map { it.state })
        assertEquals("Stop under the retest candle", rows[1].text)
        assertEquals("rule r2", rows[1].was)
        assertEquals(listOf(false, false, false, true), rows.map { it.skip })
    }

    @Test fun `rule edits make the full set of changes, keeping existing ids`() {
        val r1 = rule("r1", 1, text = "Mark the range")
        val r2 = rule("r2", 2)
        val start = RuleChanges.drafts(listOf(change("c1", RuleChangeDto.Action.replace, "r1", text = "Mark the Asia range")))

        // Rewording an already changed rule keeps its change id.
        val reworded = RuleChanges.replace(start, r1, "  Mark the London range ")
        assertEquals(listOf("c1"), reworded.map { it.id })
        assertEquals("Mark the London range", reworded.single().text)

        // Back to the Base wording drops the change.
        assertTrue(RuleChanges.replace(start, r1, "Mark the range").isEmpty())

        // Leaving a rule out; an added rule goes after every other.
        val removed = RuleChanges.remove(start, r2)
        assertEquals(RuleChangeInput.Action.remove, removed.last().action)
        val added = RuleChanges.add(removed, listOf(r1, r2), skip = true, text = "News")
        assertEquals(3L, added.last().position)
        assertEquals(true, added.last().skip)

        val inputs = RuleChanges.inputs(added)
        assertEquals(listOf("c1", null, null), inputs.map { it.id })
        assertEquals(listOf("r1", "r2", null), inputs.map { it.setupRuleId })
        assertEquals(RuleChangeInput.Kind.skip, inputs.last().kind)
        assertNull(inputs.first().kind)

        assertEquals(listOf("r2"), RuleChanges.undo(removed, "r1").map { it.setupRuleId })
    }

    @Test fun `added rules can be reworded and dropped`() {
        val start = RuleChanges.drafts(listOf(change("c9", RuleChangeDto.Action.add, text = "Only after 08:00", position = 4, skip = false)))
        assertEquals("Only after 09:00", RuleChanges.editAdded(start, "c9", "Only after 09:00 ").single().text)
        assertTrue(RuleChanges.dropAdded(start, "c9").isEmpty())
    }

    @Test fun `rules move among their own kind`() {
        val rules = listOf(rule("e1", 1), rule("s1", 2, skip = true), rule("e2", 3), rule("e3", 4))
        assertEquals(listOf("e2", "s1", "e1", "e3"), moveRule(rules, "e2", up = true))
        assertEquals(listOf("e1", "s1", "e3", "e2"), moveRule(rules, "e2", up = false))
        assertNull(moveRule(rules, "e1", up = true))
        assertNull(moveRule(rules, "s1", up = false))
        assertNull(moveRule(rules, "missing", up = true))
    }

    @Test fun `testing progress is closed trades over the goal, capped at done`() {
        assertEquals(0.3f, testingProgress(variant("B", VariantDto.Status.testing)), 0.0001f)
        assertEquals(1f, testingProgress(variant("B", VariantDto.Status.testing, decideAfter = 4)), 0.0001f)
    }

    @Test fun `live variants leave retired ones out, by key`() {
        val s = setup(listOf(variant("C", VariantDto.Status.testing), variant("A", VariantDto.Status.main), variant("B", VariantDto.Status.retired)))
        assertEquals(listOf("A", "C"), liveVariants(s).map { it.key })
    }
}
