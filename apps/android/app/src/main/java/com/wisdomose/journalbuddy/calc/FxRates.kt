package com.wisdomose.journalbuddy.calc

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * The app's copy of the API's rate selection (`chooseRate` in apps/api/src/calc/fx.ts, PLAN.md §5),
 * for Log trade offline: it runs over the rows cached from `GET /fx-rates` exactly as the server runs
 * over the stored ones. The server's choice is final and overrides this on sync. The cases in
 * spec/calc-cases/fx-rates.json hold both copies to the same answers.
 */
object FxRates {
    /** A stored row: 1 [base] = [rate] [quote] on [date] (YYYY-MM-DD). */
    data class Row(val date: String, val base: String, val quote: String, val rate: BigDecimal)

    /** [rate] to 10 significant digits (the value stored on the trade); [date] is null when no conversion was needed. */
    data class Chosen(val rate: BigDecimal, val date: String?)

    /** A chosen rate: half-even to 10 significant digits. */
    private val RATE = MathContext(10, RoundingMode.HALF_EVEN)

    /** Cross currencies, in the order they are tried. Stored rows are EUR-based. */
    private val PIVOTS = listOf("EUR", "USD")

    /** USDT is priced as dollars. */
    private fun normalise(ccy: String): String = ccy.uppercase().let { if (it == "USDT") "USD" else it }

    /**
     * The rate converting [from] into [to] on [on]: 1 for the same currency (USDT = USD); otherwise
     * the latest date on or before [on] where the pair resolves, every leg from that date — a row,
     * the inverse of a row, a cross through EUR, then through USD. null when nothing resolves.
     */
    fun chooseRate(rows: List<Row>, from: String, to: String, on: String): Chosen? {
        val a = normalise(from)
        val b = normalise(to)
        if (a == b) return Chosen(BigDecimal.ONE, null)

        val byDate = sortedMapOf<String, MutableMap<String, BigDecimal>>(reverseOrder())
        for (row in rows) {
            if (row.date > on) continue
            byDate.getOrPut(row.date) { mutableMapOf() }["${normalise(row.base)}/${normalise(row.quote)}"] = row.rate
        }
        for ((date, day) in byDate) {
            val rate = resolve(day, a, b) ?: continue
            return Chosen(rate.round(RATE), date)
        }
        return null
    }

    /** One leg on one date: a row, or the inverse of a row. */
    private fun leg(day: Map<String, BigDecimal>, from: String, to: String): BigDecimal? {
        if (from == to) return BigDecimal.ONE
        day["$from/$to"]?.let { return it }
        val inverse = day["$to/$from"] ?: return null
        return if (inverse.signum() == 0) null else BigDecimal.ONE.divide(inverse, TradeMath.MC)
    }

    private fun resolve(day: Map<String, BigDecimal>, from: String, to: String): BigDecimal? {
        leg(day, from, to)?.let { return it }
        for (pivot in PIVOTS) {
            // pivot → to ÷ pivot → from
            val toLeg = leg(day, pivot, to) ?: continue
            val fromLeg = leg(day, pivot, from) ?: continue
            if (fromLeg.signum() != 0) return toLeg.divide(fromLeg, TradeMath.MC)
        }
        return null
    }
}
