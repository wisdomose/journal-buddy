package com.wisdomose.journalbuddy.ui.analytics

import androidx.annotation.Keep
import com.wisdomose.journalbuddy.api.apis.AnalyticsApi
import com.wisdomose.journalbuddy.api.models.AmountsDto
import com.wisdomose.journalbuddy.api.models.BreakdownGroupDto
import com.wisdomose.journalbuddy.api.models.DistributionDto
import com.wisdomose.journalbuddy.api.models.MistakesDto
import com.wisdomose.journalbuddy.api.models.RuleBreakCostDto
import com.wisdomose.journalbuddy.api.models.SettingsDto
import com.wisdomose.journalbuddy.api.models.UnitsDto
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.RangePreset
import java.math.BigDecimal
import java.time.LocalDate

/** The unit results are shown in: the user's `display_unit` (Settings · Show results in). */
enum class ResultUnit {
    R, Money, Pips;

    companion object {
        fun of(unit: SettingsDto.DisplayUnit?): ResultUnit = when (unit) {
            SettingsDto.DisplayUnit.money -> Money
            SettingsDto.DisplayUnit.pips -> Pips
            else -> R
        }

        fun of(unit: UnitsDto.DisplayUnit?): ResultUnit = when (unit) {
            UnitsDto.DisplayUnit.money -> Money
            UnitsDto.DisplayUnit.pips -> Pips
            else -> R
        }
    }
}

/** An amount in [unit]. */
fun AmountsDto.of(unit: ResultUnit): BigDecimal? = Format.dec(
    when (unit) {
        ResultUnit.R -> r
        ResultUnit.Money -> money
        ResultUnit.Pips -> pips
    },
)

/** "+1.2R", "+$312", "+42": the number in [unit]; the screen adds the pips word. */
fun formatAmount(value: BigDecimal?, unit: ResultUnit, currency: String): String = when (unit) {
    ResultUnit.R -> Format.r(value)
    ResultUnit.Money -> Format.money(value, currency, 0, signed = true)
    ResultUnit.Pips -> value?.let {
        val plain = it.setScale(1, java.math.RoundingMode.HALF_EVEN).stripTrailingZeros().abs().toPlainString()
        (if (it.signum() > 0) "+" else if (it.signum() < 0) Format.MINUS else "") + plain
    } ?: "—"
}

/**
 * The period Analytics shows: a preset, which moves with the day (so its cached answer is found again
 * tomorrow), or the days picked. Null ends mean open (all time).
 */
data class AnalyticsRange(val preset: RangePreset?, val from: LocalDate?, val to: LocalDate?) {
    /** Names the range in cache keys. */
    val key: String get() = preset?.key ?: "${from ?: "start"}_${to ?: "now"}"

    /** The trading days to ask for, as of [today]. */
    fun days(today: LocalDate): Pair<LocalDate?, LocalDate?> = if (preset != null) preset.from(today) to today else from to to

    companion object {
        val Default = AnalyticsRange(RangePreset.Last90Days, null, null)

        /** What `Sheet — Date range` answered: a preset when it is one as of [today]. */
        fun picked(from: LocalDate?, to: LocalDate?, today: LocalDate): AnalyticsRange =
            RangePreset.entries.firstOrNull { it.matches(from, to, today) }?.let { AnalyticsRange(it, null, null) } ?: AnalyticsRange(null, from, to)
    }
}

/** The groupings the `Group by` control offers, in its order. */
@Keep
enum class AnalyticsGroup(val by: AnalyticsApi.ByAnalyticsBreakdown) {
    Session(AnalyticsApi.ByAnalyticsBreakdown.session),
    Setup(AnalyticsApi.ByAnalyticsBreakdown.setup),
    Pair(AnalyticsApi.ByAnalyticsBreakdown.instrument),
    Weekday(AnalyticsApi.ByAnalyticsBreakdown.weekday),
}

/** One bar of the breakdown card: [fraction] of the track, longest for the largest size. */
data class BreakdownBar(val key: String, val name: String?, val trades: Long, val value: BigDecimal?, val fraction: Float)

/**
 * The breakdown as bars. In R each bar is the group's average R, as the frame has it; in money and pips,
 * which have no average, its net. Bars scale to the largest size; a group with nothing to show is empty.
 */
fun breakdownBars(groups: List<BreakdownGroupDto>, unit: ResultUnit): List<BreakdownBar> {
    val values = groups.map { g -> if (unit == ResultUnit.R) Format.dec(g.avgR) else g.net.of(unit).takeIf { g.trades > 0 } }
    val max = values.mapNotNull { it?.abs() }.maxOrNull()?.takeIf { it.signum() > 0 }
    return groups.mapIndexed { i, g ->
        val v = values[i]
        val fraction = if (v == null || max == null) 0f else v.abs().divide(max, 4, java.math.RoundingMode.HALF_EVEN).toFloat()
        BreakdownBar(g.key, g.name, g.trades, v, fraction)
    }
}

/** A histogram column: trades whose R falls in [[lower], lower + width). */
data class HistogramColumn(val lower: BigDecimal, val trades: Long, val fraction: Float) {
    val sign: Int get() = lower.signum()
}

fun histogram(d: DistributionDto): List<HistogramColumn> {
    val max = d.bins.maxOfOrNull { it.trades }?.takeIf { it > 0 } ?: return emptyList()
    return d.bins.mapNotNull { b -> Format.dec(b.r)?.let { HistogramColumn(it, b.trades, b.trades.toFloat() / max) } }
}

/** "−2R", "0", "+1R", "+0.5R": a bin's lower edge. */
fun binLabel(lower: BigDecimal): String {
    if (lower.signum() == 0) return "0"
    val plain = lower.abs().stripTrailingZeros().toPlainString()
    return (if (lower.signum() < 0) Format.MINUS else "+") + plain + "R"
}

/** Which labels to write under [count] columns: every one up to 9, else about seven spread evenly. */
fun labelEvery(count: Int): Int = if (count <= 9) 1 else (count + 6) / 7

/** One line of "What mistakes cost you". */
sealed interface MistakeName {
    data class Tag(val name: String) : MistakeName
    data class Break(val kind: RuleBreakCostDto.Kind) : MistakeName
    data class Rule(val text: String, val setupName: String) : MistakeName
}

data class MistakeRow(val name: MistakeName, val trades: Long, val value: BigDecimal?)

/**
 * Mistake tags, rule-break kinds and checklist rules not followed, in one list, costliest first. The
 * "a rule wasn't followed" break is left out: the rules themselves are listed.
 */
fun mistakeRows(m: MistakesDto, unit: ResultUnit): List<MistakeRow> {
    val rows = m.tags.map { MistakeRow(MistakeName.Tag(it.name), it.trades, it.net.of(unit)) } +
        m.ruleBreaks.filter { it.kind != RuleBreakCostDto.Kind.unchecked_rule }.map { MistakeRow(MistakeName.Break(it.kind), it.trades, it.net.of(unit)) } +
        m.skippedRules.map { MistakeRow(MistakeName.Rule(it.text, it.setupName), it.trades, it.net.of(unit)) }
    // Stable: equal costs keep the server's order. No value (money left unconverted) goes last.
    return rows.sortedWith(compareBy<MistakeRow> { it.value == null }.thenBy { it.value ?: BigDecimal.ZERO })
}
