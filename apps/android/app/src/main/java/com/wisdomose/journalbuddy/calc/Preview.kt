package com.wisdomose.journalbuddy.calc

import com.wisdomose.journalbuddy.calc.TradeMath.Direction
import com.wisdomose.journalbuddy.calc.TradeMath.RiskMode
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Log trade's risk line (PLAN.md §1, §5): what the chosen risk comes to for these prices. Every number is
 * the app's copy of the server's formula ([TradeMath]); the server recomputes them all when the trade
 * syncs and its numbers replace these.
 */
object Preview {
    /** How the size is set: a share of equity, an amount of money, or the lots themselves (Change risk). */
    enum class Sizing { Pct, Amount, Lots }

    /** An instrument's specs, as the trade keeps a copy of them (§6). */
    data class Specs(val contractSize: BigDecimal, val sizeStep: BigDecimal, val pipSize: BigDecimal)

    data class Line(
        /** Lots, a whole number of size steps. */
        val size: BigDecimal,
        /** What the size risks at the stop, in the account currency, to 2 decimals. */
        val riskAmount: BigDecimal,
        /** [riskAmount] as a share of equity, to 2 decimals; null with no equity. */
        val riskPct: BigDecimal?,
        val plannedR: BigDecimal?,
        val stopPips: BigDecimal,
        val targetPips: BigDecimal?,
    )

    /**
     * null while the line can't be worked out: a stop equal to the entry, a rate not known, or a size that
     * rounds down to nothing.
     */
    fun line(
        equity: BigDecimal,
        sizing: Sizing,
        value: BigDecimal,
        direction: Direction,
        entry: BigDecimal,
        stop: BigDecimal,
        target: BigDecimal?,
        specs: Specs,
        rate: BigDecimal,
    ): Line? {
        if (TradeMath.stopDistance(entry, stop).signum() == 0 || value.signum() <= 0) return null
        val size = when (sizing) {
            Sizing.Lots -> value.divide(specs.sizeStep, TradeMath.MC).setScale(0, RoundingMode.FLOOR).multiply(specs.sizeStep, TradeMath.MC)
            Sizing.Pct, Sizing.Amount -> {
                val money = TradeMath.riskMoney(equity, if (sizing == Sizing.Pct) RiskMode.PCT else RiskMode.AMOUNT, value)
                TradeMath.positionSize(money, entry, stop, specs.contractSize, rate, specs.sizeStep) ?: return null
            }
        }
        if (size.signum() <= 0) return null
        val risk = TradeMath.riskAmount(entry, stop, size, specs.contractSize, rate)
        return Line(
            size = size.stripTrailingZeros(),
            riskAmount = risk,
            riskPct = if (equity.signum() > 0) risk.multiply(BigDecimal(100), TradeMath.MC).divide(equity, TradeMath.MC).setScale(2, RoundingMode.HALF_EVEN) else null,
            plannedR = TradeMath.plannedR(direction, entry, stop, target),
            stopPips = TradeMath.pipsBetween(entry, stop, specs.pipSize),
            targetPips = target?.let { TradeMath.pipsBetween(entry, it, specs.pipSize) },
        )
    }

    /** A setup's risk limit as money: `equity × % ÷ 100` rounded to 2 decimals, or the fixed amount (§5, rule breaks). */
    fun limitMoney(equity: BigDecimal, mode: RiskMode, value: BigDecimal): BigDecimal =
        TradeMath.money(TradeMath.riskMoney(equity, mode, value))
}
