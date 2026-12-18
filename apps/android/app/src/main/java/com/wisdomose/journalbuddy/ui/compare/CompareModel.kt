package com.wisdomose.journalbuddy.ui.compare

import com.wisdomose.journalbuddy.api.models.BestDto
import com.wisdomose.journalbuddy.api.models.ComparisonDto
import com.wisdomose.journalbuddy.api.models.ComparisonItemInput
import com.wisdomose.journalbuddy.api.models.SetupDto
import com.wisdomose.journalbuddy.api.models.VariantDto
import com.wisdomose.journalbuddy.ui.Format
import com.wisdomose.journalbuddy.ui.analytics.AnalyticsRange
import com.wisdomose.journalbuddy.ui.playbook.liveVariants
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/** Compare takes 2 to 4 items (PLAN.md §1, `GET /compare`). */
const val MIN_PICKS = 2
const val MAX_PICKS = 4

/** One thing compared: a whole setup ([variantId] null: all its variants) or one variant of it. */
data class ComparePick(val setupId: String, val variantId: String? = null) {
    /** As `GET /compare?items=` takes it. */
    val ref: String get() = if (variantId != null) "variant:$variantId" else "setup:$setupId"

    val input: ComparisonItemInput get() = ComparisonItemInput(setupId = setupId, variantId = variantId)

    companion object {
        /** The picks in a route argument: "setupId" or "setupId/variantId", comma-separated. */
        fun encode(picks: List<ComparePick>): String = picks.joinToString(",") { if (it.variantId != null) "${it.setupId}/${it.variantId}" else it.setupId }

        fun decode(value: String): List<ComparePick> = value.split(",").map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
            val (setup, variant) = part.split("/", limit = 2).let { it[0] to it.getOrNull(1)?.takeIf(String::isNotEmpty) }
            ComparePick(setup, variant)
        }.distinct().take(MAX_PICKS)

        /** A saved view's items. */
        fun of(saved: ComparisonDto): List<ComparePick> = saved.items.map { ComparePick(it.setupId, it.variantId) }
    }
}

/** Adds [pick], or takes it off when it is there. Nothing is added past [MAX_PICKS]. Order is kept: it sets the colours. */
fun toggle(picks: List<ComparePick>, pick: ComparePick): List<ComparePick> = when {
    pick in picks -> picks - pick
    picks.size >= MAX_PICKS -> picks
    else -> picks + pick
}

/** What the Setup screen's Compare opens with: the setup's variants still in use, up to four; none when there is only one. */
fun picksForSetup(setup: SetupDto): List<ComparePick> {
    val live = liveVariants(setup)
    if (live.size < MIN_PICKS) return emptyList()
    val ordered = live.sortedBy { if (it.status == VariantDto.Status.main) 0 else 1 }
    return ordered.take(MAX_PICKS).map { ComparePick(setup.id, it.id) }
}

/** A setup's own group in `Sheet — Add to compare` (it has variants to pick from), or a line in "Other setups". */
data class PickGroup(val setup: SetupDto, val variants: List<VariantDto>)

/**
 * The sheet's lists: setups with more than one variant in use each get a group ("All variants", then each
 * variant), the rest are picked whole under "Other setups". Archived setups are left out; [first] (the
 * setup Compare was opened from) leads.
 */
fun pickGroups(setups: List<SetupDto>, first: String? = null): Pair<List<PickGroup>, List<SetupDto>> {
    val active = setups.filter { !it.archived }.sortedBy { if (it.id == first) 0 else 1 }
    val (grouped, single) = active.partition { liveVariants(it).size > 1 }
    return grouped.map { PickGroup(it, liveVariants(it)) } to single
}

/** A pick's name as the phone's setups have it: the variant's, or the setup's for a whole setup. Null once it is gone. */
fun pickName(pick: ComparePick, setups: List<SetupDto>): Named? {
    val setup = setups.firstOrNull { it.id == pick.setupId } ?: return null
    if (pick.variantId == null) return Named(setup.name, setup.name, whole = true)
    val variant = setup.variants.firstOrNull { it.id == pick.variantId } ?: return null
    return Named(variant.name, setup.name, whole = false)
}

/** An item's name and its setup's. */
data class Named(val name: String, val setupName: String, val whole: Boolean)

/**
 * The names to show: each item's own, but where two items share one (two setups' "Base"), the setup's name
 * goes in front: "London breakout · Base". A whole setup shares its setup's name with itself only.
 */
fun labels(items: List<Named?>): List<String> = items.map { n ->
    if (n == null) return@map "—"
    val clash = items.count { it != null && it.name == n.name } > 1
    if (clash && !n.whole) "${n.setupName} · ${n.name}" else n.name
}

/** The metrics the table shows, in its order; [best] reads the item(s) the server marks best. */
enum class Metric(val best: ((BestDto) -> List<String>)?) {
    Trades(null),
    WinRate({ it.winRate }),
    AvgR({ it.avgR }),
    Net({ it.netR }),
    ProfitFactor({ it.profitFactor }),
    WorstDip({ it.worstDipR }),
    RulesFollowed({ it.rulesFollowedPct }),
    BestSession(null),
}

fun isBest(best: BestDto, metric: Metric, ref: String): Boolean = metric.best?.invoke(best)?.contains(ref) == true

/** "2.8", "3.25"; "∞" when nothing lost and something won (the server's null), "—" with no trades. */
fun profitFactorText(value: String?, netR: String?, trades: Long): String {
    if (trades == 0L) return "—"
    val v = Format.dec(value)
    if (v == null) return if ((Format.dec(netR)?.signum() ?: 0) > 0) "∞" else "—"
    val plain = v.setScale(2, RoundingMode.HALF_EVEN).stripTrailingZeros().let { if (it.scale() < 1) it.setScale(1) else it }
    return plain.toPlainString()
}

/** The running R series as chart values: one line per item, trade 1, 2, 3… */
fun chartLines(series: List<List<String>>): List<List<Float>> = series.map { s -> s.map { Format.dec(it)?.toFloat() ?: 0f } }

/** A cache key for the picks and period. */
fun compareRefs(picks: List<ComparePick>): List<String> = picks.map { it.ref }

/** The period of a saved view as Compare holds it: a preset again when it is one as of [today]; null ends are open. */
fun savedRange(saved: ComparisonDto, today: LocalDate): AnalyticsRange {
    val from = saved.from?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val to = saved.to?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    return AnalyticsRange.picked(from, to, today)
}

/** The rule numbers two variants share, "1, 2, 3 and 5"-style input: sorted, comma-separated. */
fun ruleNumbers(numbers: List<Long>): String = numbers.sorted().joinToString(", ")

/** Whether [value] is below zero (a red figure). */
fun negative(value: String?): Boolean = (Format.dec(value) ?: BigDecimal.ZERO).signum() < 0
