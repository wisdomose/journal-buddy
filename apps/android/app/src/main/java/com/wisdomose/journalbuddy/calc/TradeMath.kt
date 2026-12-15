package com.wisdomose.journalbuddy.calc

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * The app's copy of the preview formulas (PLAN.md §5): position size, risk amount, planned and
 * realized R, pips, and gross/net P&L of a trade closed offline. The API's calculation module
 * (apps/api/src/calc) is final and overrides these on sync.
 *
 * Every operation rounds to 28 significant digits, half-even, in the order written in the
 * spec/calc-cases headers, so both copies round at the same steps. The unit tests run those cases.
 * Changing a formula means changing both copies and adding a case.
 */
object TradeMath {
    /** 28 significant digits, half-even: the intermediate precision named in spec/calc-cases. */
    val MC = MathContext(28, RoundingMode.HALF_EVEN)

    private val HUNDRED = BigDecimal(100)

    enum class Direction { LONG, SHORT }
    enum class RiskMode { PCT, AMOUNT }

    data class Exit(val price: BigDecimal, val size: BigDecimal)

    private fun sign(direction: Direction) = if (direction == Direction.LONG) BigDecimal.ONE else BigDecimal.ONE.negate()

    fun money(x: BigDecimal): BigDecimal = x.setScale(2, RoundingMode.HALF_EVEN)
    fun r(x: BigDecimal): BigDecimal = x.setScale(2, RoundingMode.HALF_EVEN)
    fun pips(x: BigDecimal): BigDecimal = x.setScale(1, RoundingMode.HALF_EVEN)

    /** |entry − stop|. */
    fun stopDistance(entry: BigDecimal, stop: BigDecimal): BigDecimal = entry.subtract(stop, MC).abs()

    /** dir × (target − entry) ÷ stop distance, to 2 decimals; null without a target or a stop distance. */
    fun plannedR(direction: Direction, entry: BigDecimal, stopInitial: BigDecimal, target: BigDecimal?): BigDecimal? {
        val distance = stopDistance(entry, stopInitial)
        if (target == null || distance.signum() == 0) return null
        return r(sign(direction).multiply(target.subtract(entry, MC), MC).divide(distance, MC))
    }

    /** Σ(price × size) ÷ Σ size over the exits in order; null without exits. */
    fun averageExit(exits: List<Exit>): BigDecimal? {
        if (exits.isEmpty()) return null
        var weighted = BigDecimal.ZERO
        var size = BigDecimal.ZERO
        for (exit in exits) {
            weighted = weighted.add(exit.price.multiply(exit.size, MC), MC)
            size = size.add(exit.size, MC)
        }
        return if (size.signum() == 0) null else weighted.divide(size, MC)
    }

    /** dir × (average exit − entry) ÷ stop distance, to 2 decimals, against the first stop set. Ignores fees. */
    fun realizedR(direction: Direction, entry: BigDecimal, stopInitial: BigDecimal, exits: List<Exit>): BigDecimal? {
        val distance = stopDistance(entry, stopInitial)
        val exit = averageExit(exits)
        if (exit == null || distance.signum() == 0) return null
        return r(sign(direction).multiply(exit.subtract(entry, MC), MC).divide(distance, MC))
    }

    /** equity × % ÷ 100, or the fixed amount; unrounded (round with [money] to show it). */
    fun riskMoney(equity: BigDecimal, mode: RiskMode, value: BigDecimal): BigDecimal =
        if (mode == RiskMode.PCT) equity.multiply(value, MC).divide(HUNDRED, MC) else value

    /** floor(risk money ÷ (stop distance × contract size × rate) ÷ size step) × size step; null when stop = entry. */
    fun positionSize(
        riskMoney: BigDecimal,
        entry: BigDecimal,
        stop: BigDecimal,
        contractSize: BigDecimal,
        rate: BigDecimal,
        sizeStep: BigDecimal,
    ): BigDecimal? {
        val perUnit = stopDistance(entry, stop).multiply(contractSize, MC).multiply(rate, MC)
        if (perUnit.signum() == 0) return null
        return riskMoney.divide(perUnit, MC).divide(sizeStep, MC).setScale(0, RoundingMode.FLOOR).multiply(sizeStep, MC)
    }

    /** stop distance × size × contract size × rate, as money. */
    fun riskAmount(entry: BigDecimal, stop: BigDecimal, size: BigDecimal, contractSize: BigDecimal, rate: BigDecimal): BigDecimal =
        money(stopDistance(entry, stop).multiply(size, MC).multiply(contractSize, MC).multiply(rate, MC))

    /** |to − from| ÷ pip size, to 1 decimal: the pips next to stop and target. */
    fun pipsBetween(from: BigDecimal, to: BigDecimal, pipSize: BigDecimal): BigDecimal =
        pips(to.subtract(from, MC).abs().divide(pipSize, MC))

    /** dir × (exit − entry) ÷ pip size, to 1 decimal. */
    fun resultPips(direction: Direction, entry: BigDecimal, exit: BigDecimal, pipSize: BigDecimal): BigDecimal =
        pips(sign(direction).multiply(exit.subtract(entry, MC), MC).divide(pipSize, MC))

    /** Σ over exits of dir × (exit − entry) × exit size × contract size × rate, as money. */
    fun grossPnl(direction: Direction, entry: BigDecimal, exits: List<Exit>, contractSize: BigDecimal, rate: BigDecimal): BigDecimal {
        val dir = sign(direction)
        var total = BigDecimal.ZERO
        for (exit in exits) {
            val move = dir.multiply(exit.price.subtract(entry, MC), MC)
            total = total.add(move.multiply(exit.size, MC).multiply(contractSize, MC).multiply(rate, MC), MC)
        }
        return money(total)
    }

    /** The broker's P&L when present; otherwise rounded gross − commission + swap/funding, as money. */
    fun netPnl(grossPnl: BigDecimal, commission: BigDecimal, swapFunding: BigDecimal, brokerPnl: BigDecimal? = null): BigDecimal =
        if (brokerPnl != null) money(brokerPnl) else money(grossPnl.subtract(commission, MC).add(swapFunding, MC))
}
