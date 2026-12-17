package com.wisdomose.journalbuddy.ui.playbook

import androidx.annotation.Keep
import com.wisdomose.journalbuddy.api.models.AccountDto
import com.wisdomose.journalbuddy.api.models.LimitOverridesDto
import com.wisdomose.journalbuddy.api.models.LimitsDto
import com.wisdomose.journalbuddy.api.models.RuleChangeDto
import com.wisdomose.journalbuddy.api.models.RuleChangeInput
import com.wisdomose.journalbuddy.api.models.RuleDto
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.VariantDto
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal

/** How risk per trade is set (PLAN.md §15.1): a percentage of equity or a fixed amount. */
@Keep
enum class RiskKind(val api: String) {
    Pct("pct"), Amount("amount");

    companion object {
        fun of(value: String?): RiskKind? = entries.firstOrNull { it.api == value }
    }
}

/** The four risk limits a setup has and a variant can override; [tag] names it in test tags. */
@Keep
enum class LimitField(val tag: String) {
    Risk("risk"), DailyLoss("dailyLoss"), MaxTrades("maxTrades"), Cooloff("cooloff");

    /** Whole numbers only: trades and minutes. */
    val whole: Boolean get() = this == MaxTrades || this == Cooloff
}

/** A limit's value; [kind] only for [LimitField.Risk]. */
data class LimitValue(val kind: RiskKind?, val value: BigDecimal)

object Limits {
    fun of(limits: LimitsDto, field: LimitField): LimitValue? = when (field) {
        LimitField.Risk -> dec(limits.riskValue)?.let { LimitValue(RiskKind.of(limits.riskMode.value) ?: RiskKind.Pct, it) }
        LimitField.DailyLoss -> dec(limits.dailyLossStopR)?.let { LimitValue(null, it) }
        LimitField.MaxTrades -> limits.maxTradesPerDay?.let { LimitValue(null, BigDecimal(it)) }
        LimitField.Cooloff -> limits.cooloffMinutes?.let { LimitValue(null, BigDecimal(it)) }
    }

    /** A variant's own value for [field]; null when it uses the setup's. */
    fun override(o: LimitOverridesDto, field: LimitField): LimitValue? = when (field) {
        LimitField.Risk -> {
            val kind = RiskKind.of(o.riskMode?.value)
            val value = dec(o.riskValue)
            if (kind != null && value != null) LimitValue(kind, value) else null
        }
        LimitField.DailyLoss -> dec(o.dailyLossStopR)?.let { LimitValue(null, it) }
        LimitField.MaxTrades -> o.maxTradesPerDay?.let { LimitValue(null, BigDecimal(it)) }
        LimitField.Cooloff -> o.cooloffMinutes?.let { LimitValue(null, BigDecimal(it)) }
    }

    /** The variants (not retired) that set their own [field], by key. */
    fun overridesOf(setup: SetupDto, field: LimitField): List<Pair<VariantDto, LimitValue>> =
        setup.variants.filter { it.status != VariantDto.Status.retired }.mapNotNull { v -> override(v.overrides, field)?.let { v to it } }

    fun step(field: LimitField, kind: RiskKind?): BigDecimal = when (field) {
        LimitField.Risk -> if (kind == RiskKind.Amount) BigDecimal(10) else BigDecimal("0.05")
        LimitField.DailyLoss -> BigDecimal("0.5")
        LimitField.MaxTrades -> BigDecimal.ONE
        LimitField.Cooloff -> BigDecimal(5)
    }

    fun presets(field: LimitField, kind: RiskKind?): List<BigDecimal> = when (field) {
        LimitField.Risk -> if (kind == RiskKind.Amount) listOf(100, 150, 200, 250).map(::BigDecimal) else listOf("0.25", "0.5", "0.75", "1").map(::BigDecimal)
        LimitField.DailyLoss -> listOf("1", "2", "3", "4").map(::BigDecimal)
        LimitField.MaxTrades -> listOf(1, 2, 3, 5).map(::BigDecimal)
        LimitField.Cooloff -> listOf(15, 30, 60, 120).map(::BigDecimal)
    }

    /** One step up or down from [value] (nothing yet counts as 0), never below one step. */
    fun stepped(field: LimitField, kind: RiskKind?, value: BigDecimal?, up: Boolean): BigDecimal {
        val step = step(field, kind)
        val now = value ?: BigDecimal.ZERO
        val next = if (up) now + step else now - step
        return (if (next < step) step else next).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
    }

    /** What the API takes: above 0; whole for trades and minutes; at most 8 places for risk and 2 for R. */
    fun valid(field: LimitField, value: BigDecimal?): Boolean {
        if (value == null || value.signum() <= 0) return false
        val places = value.stripTrailingZeros().scale().coerceAtLeast(0)
        return when (field) {
            LimitField.Risk -> places <= 8 && value < BigDecimal("1e12")
            LimitField.DailyLoss -> places <= 2 && value < BigDecimal("1e10")
            LimitField.MaxTrades -> places == 0 && value <= BigDecimal(1000)
            LimitField.Cooloff -> places == 0 && value <= BigDecimal(100_000)
        }
    }

    /** The PATCH body for [field]; null clears it (a setup's optional limit, or a variant's override). */
    fun body(field: LimitField, value: LimitValue?): JsonObject {
        fun num(v: BigDecimal) = JsonPrimitive(v.stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }.toPlainString())
        return JsonObject(
            when (field) {
                LimitField.Risk -> mapOf(
                    "riskMode" to (value?.kind?.let { JsonPrimitive(it.api) } ?: JsonNull),
                    "riskValue" to (value?.let { num(it.value) } ?: JsonNull),
                )
                LimitField.DailyLoss -> mapOf("dailyLossStopR" to (value?.let { num(it.value) } ?: JsonNull))
                LimitField.MaxTrades -> mapOf("maxTradesPerDay" to (value?.let { JsonPrimitive(it.value.longValueExact()) } ?: JsonNull))
                LimitField.Cooloff -> mapOf("cooloffMinutes" to (value?.let { JsonPrimitive(it.value.longValueExact()) } ?: JsonNull))
            },
        )
    }

    /** The one currency every active account uses, to show fixed amounts in; null when they differ. */
    fun sharedCurrency(accounts: List<AccountDto>): String? = accounts.filter { !it.archived }.map { it.accountCurrency }.distinct().singleOrNull()

    private fun dec(v: String?): BigDecimal? = v?.let { runCatching { BigDecimal(it) }.getOrNull() }
}

/** How a rule reads in a variant against the Base rules. */
@Keep
enum class RuleState { Base, Changed, Added, Removed }

/** A line in a variant's rules: the Base rule as it is, replaced (with what it [was]), removed, or added. */
data class VariantRuleRow(
    val skip: Boolean,
    val text: String,
    val was: String?,
    val state: RuleState,
    val setupRuleId: String?,
    val changeId: String?,
    val position: Long,
)

/**
 * A variant's rules as the Log trade checklist will have them (the server's `effectiveRules`, in its order),
 * plus the Base rules it removes, so they can be put back.
 */
fun variantRuleRows(rules: List<RuleDto>, changes: List<RuleChangeDto>): List<VariantRuleRow> {
    val bySetupRule = changes.filter { it.action != RuleChangeDto.Action.add && it.setupRuleId != null }.associateBy { it.setupRuleId!! }
    data class Sorted(val row: VariantRuleRow, val baseSlot: Boolean, val sortId: String)
    val rows = mutableListOf<Sorted>()
    for (r in rules) {
        val skip = r.kind == RuleDto.Kind.skip
        val c = bySetupRule[r.id]
        val row = when (c?.action) {
            RuleChangeDto.Action.remove -> VariantRuleRow(skip, r.text, null, RuleState.Removed, r.id, c.id, r.position)
            RuleChangeDto.Action.replace -> VariantRuleRow(
                c.kind?.let { it == RuleChangeDto.Kind.skip } ?: skip, c.text ?: r.text, r.text, RuleState.Changed, r.id, c.id, c.position ?: r.position,
            )
            else -> VariantRuleRow(skip, r.text, null, RuleState.Base, r.id, null, r.position)
        }
        rows += Sorted(row, true, r.id)
    }
    for (c in changes.filter { it.action == RuleChangeDto.Action.add }) {
        rows += Sorted(VariantRuleRow(c.kind == RuleChangeDto.Kind.skip, c.text.orEmpty(), null, RuleState.Added, null, c.id, c.position ?: Long.MAX_VALUE), false, c.id)
    }
    return rows.sortedWith(compareBy<Sorted> { it.row.position }.thenBy { if (it.baseSlot) 0 else 1 }.thenBy { it.sortId }).map { it.row }
}

/** A variant's change to the Base rules while it is being edited; [id] null for one not yet saved. */
data class ChangeDraft(val id: String?, val action: RuleChangeInput.Action, val setupRuleId: String?, val skip: Boolean?, val text: String?, val position: Long?)

/** Edits to a variant's rule changes. Each returns the full set, which `PATCH /variants/{id}` takes whole. */
object RuleChanges {
    fun drafts(changes: List<RuleChangeDto>): List<ChangeDraft> = changes.map { c ->
        ChangeDraft(
            id = c.id,
            action = RuleChangeInput.Action.entries.first { it.value == c.action.value },
            setupRuleId = c.setupRuleId,
            skip = c.kind?.let { it == RuleChangeDto.Kind.skip },
            text = c.text,
            position = c.position,
        )
    }

    /** The Base rule reworded for this variant; its own wording again drops the change. */
    fun replace(drafts: List<ChangeDraft>, base: RuleDto, text: String): List<ChangeDraft> {
        val t = text.trim()
        if (t == base.text) return undo(drafts, base.id)
        val existing = drafts.firstOrNull { it.setupRuleId == base.id }
        val change = existing?.copy(action = RuleChangeInput.Action.replace, text = t)
            ?: ChangeDraft(null, RuleChangeInput.Action.replace, base.id, null, t, null)
        return if (existing == null) drafts + change else drafts.map { if (it === existing) change else it }
    }

    /** The Base rule left out of this variant. */
    fun remove(drafts: List<ChangeDraft>, base: RuleDto): List<ChangeDraft> {
        val existing = drafts.firstOrNull { it.setupRuleId == base.id }
        val change = existing?.copy(action = RuleChangeInput.Action.remove, skip = null, text = null, position = null)
            ?: ChangeDraft(null, RuleChangeInput.Action.remove, base.id, null, null, null)
        return if (existing == null) drafts + change else drafts.map { if (it === existing) change else it }
    }

    /** The Base rule as it is again. */
    fun undo(drafts: List<ChangeDraft>, setupRuleId: String): List<ChangeDraft> = drafts.filterNot { it.setupRuleId == setupRuleId }

    /** A rule only this variant has, after every other rule. */
    fun add(drafts: List<ChangeDraft>, rules: List<RuleDto>, skip: Boolean, text: String): List<ChangeDraft> {
        val last = (rules.map { it.position } + drafts.mapNotNull { it.position }).maxOrNull() ?: 0L
        return drafts + ChangeDraft(null, RuleChangeInput.Action.add, null, skip, text.trim(), last + 1)
    }

    fun editAdded(drafts: List<ChangeDraft>, changeId: String, text: String): List<ChangeDraft> =
        drafts.map { if (it.id == changeId) it.copy(text = text.trim()) else it }

    fun dropAdded(drafts: List<ChangeDraft>, changeId: String): List<ChangeDraft> = drafts.filterNot { it.id == changeId }

    fun inputs(drafts: List<ChangeDraft>): List<RuleChangeInput> = drafts.map { d ->
        RuleChangeInput(
            action = d.action,
            id = d.id,
            setupRuleId = d.setupRuleId,
            kind = d.skip?.let { if (it) RuleChangeInput.Kind.skip else RuleChangeInput.Kind.entry },
            text = d.text,
            position = d.position,
        )
    }
}

/**
 * The Base rules' new order after moving [id] one place [up] or down among the rules of its own kind (entry
 * rules and skip rules are listed apart, but share one order). Null when it can't move that way.
 */
fun moveRule(rules: List<RuleDto>, id: String, up: Boolean): List<String>? {
    val ordered = rules.sortedBy { it.position }
    val i = ordered.indexOfFirst { it.id == id }
    if (i < 0) return null
    val kind = ordered[i].kind
    val j = if (up) (i - 1 downTo 0).firstOrNull { ordered[it].kind == kind } else (i + 1 until ordered.size).firstOrNull { ordered[it].kind == kind }
    if (j == null) return null
    val ids = ordered.map { it.id }.toMutableList()
    ids[i] = ids[j].also { ids[j] = ids[i] }
    return ids
}

/** The variants in play: main and testing, by key. */
fun liveVariants(setup: SetupDto): List<VariantDto> = setup.variants.filter { it.status != VariantDto.Status.retired }.sortedBy { it.key }

/** "6 of 20": a testing variant's closed trades against its sample-size goal, for the progress bar. */
fun testingProgress(v: VariantDto): Float =
    if (v.decideAfterTrades <= 0) 1f else (v.stats.trades.toFloat() / v.decideAfterTrades).coerceIn(0f, 1f)
