import { Decimal } from "decimal.js";
import { dec, type DecimalInput, HUNDRED, roundMoney, roundR, ZERO } from "./decimal.js";

/**
 * Results over many closed trades (PLAN.md §7: analytics, Compare, reports). Server only; the cases
 * are in spec/calc-cases/analytics.json. R ignores fees; a trade with no stop has no R and counts in
 * money and pips only, and its result comes from its net P&L.
 */

export type TradeOutcome = "win" | "loss" | "breakeven";

export interface ClosedResult {
  /** null: the trade had no stop, so no R. */
  realizedR: DecimalInput | null;
  /** Net P&L in the account's own currency: its sign is the trade's result when it has no R. */
  netPnl: DecimalInput | null;
  /** The net P&L in the currency being summed; null when no rate converts it. Left out: netPnl. */
  money?: DecimalInput | null;
  /** Result in pips (points for indices and crypto). */
  pips: DecimalInput | null;
}

const moneyOf = (t: ClosedResult) => (t.money === undefined ? t.netPnl : t.money);

/**
 * Win above 0, loss below, breakeven at 0: by realized R, else by the net P&L in the account's own
 * currency (always known once closed, and converting it can't change its sign), else by pips. Only a
 * trade with none of them (never a closed one) has no result.
 */
export function resultOf(t: { realizedR: DecimalInput | null; netPnl: DecimalInput | null; pips?: DecimalInput | null }): TradeOutcome | null {
  const value = t.realizedR ?? t.netPnl ?? t.pips ?? null;
  if (value == null) return null;
  const v = dec(value);
  return v.gt(0) ? "win" : v.lt(0) ? "loss" : "breakeven";
}

/** n ÷ of × 100, half-even to 1 decimal; null when `of` is 0. */
export function percent(n: number, of: number): Decimal | null {
  return of === 0 ? null : dec(String(n)).times(HUNDRED).div(of).toDecimalPlaces(1, Decimal.ROUND_HALF_EVEN);
}

export interface ResultSummary {
  /** Closed trades. */
  trades: number;
  wins: number;
  losses: number;
  breakeven: number;
  /** wins ÷ trades × 100, 1 decimal. */
  winRate: Decimal | null;
  /** Trades that have R (a stop). */
  withR: number;
  /** Σ realized R. */
  netR: Decimal;
  /** netR ÷ withR, 2 decimals. Equal to the expectancy in R: win rate × average win − loss rate × average loss. */
  avgR: Decimal | null;
  /** Average R of the winning trades with R, 2 decimals. */
  avgWinR: Decimal | null;
  /** Average R of the losing trades with R (negative), 2 decimals. */
  avgLossR: Decimal | null;
  /** Σ R of wins ÷ |Σ R of losses|, 2 decimals; null with no losing R. */
  profitFactor: Decimal | null;
  /** Σ money over the trades whose money is known (0 with none). */
  netMoney: Decimal;
  /** netMoney ÷ the trades whose money is known; null with none. */
  expectancyMoney: Decimal | null;
  /** Trades left out of the money because no rate converts them. */
  unconvertedTrades: number;
  /** Σ pips, 1 decimal. */
  netPips: Decimal;
  /** netPips ÷ trades, 1 decimal. */
  expectancyPips: Decimal | null;
}

export function summarize(trades: readonly ClosedResult[]): ResultSummary {
  let wins = 0;
  let losses = 0;
  let breakeven = 0;
  let withR = 0;
  let netR = ZERO;
  let winR = ZERO;
  let winRCount = 0;
  let lossR = ZERO;
  let lossRCount = 0;
  let money = ZERO;
  let converted = 0;
  let pips = ZERO;
  for (const t of trades) {
    const result = resultOf(t);
    if (result === "win") wins++;
    else if (result === "loss") losses++;
    else if (result === "breakeven") breakeven++;
    if (t.realizedR != null) {
      const r = dec(t.realizedR);
      withR++;
      netR = netR.plus(r);
      if (r.gt(0)) {
        winR = winR.plus(r);
        winRCount++;
      } else if (r.lt(0)) {
        lossR = lossR.plus(r);
        lossRCount++;
      }
    }
    const m = moneyOf(t);
    if (m != null) {
      money = money.plus(m);
      converted++;
    }
    if (t.pips != null) pips = pips.plus(t.pips);
  }
  const n = trades.length;
  return {
    trades: n,
    wins,
    losses,
    breakeven,
    winRate: percent(wins, n),
    withR,
    netR,
    avgR: withR === 0 ? null : roundR(netR.div(withR)),
    avgWinR: winRCount === 0 ? null : roundR(winR.div(winRCount)),
    avgLossR: lossRCount === 0 ? null : roundR(lossR.div(lossRCount)),
    profitFactor: lossRCount === 0 ? null : winR.div(lossR.abs()).toDecimalPlaces(2, Decimal.ROUND_HALF_EVEN),
    netMoney: roundMoney(money),
    expectancyMoney: converted === 0 ? null : roundMoney(money.div(converted)),
    unconvertedTrades: n - converted,
    netPips: pips.toDecimalPlaces(1, Decimal.ROUND_HALF_EVEN),
    expectancyPips: n === 0 ? null : pips.div(n).toDecimalPlaces(1, Decimal.ROUND_HALF_EVEN),
  };
}

/** Running totals: after each value, the sum so far. */
export function cumulative(values: readonly DecimalInput[]): Decimal[] {
  let total = ZERO;
  return values.map((v) => (total = total.plus(v)));
}

/**
 * The worst dip (maximum drawdown) of a run of results in order: the largest fall of the running
 * total from its highest point so far, the start (0) included. 0 or negative.
 */
export function worstDip(values: readonly DecimalInput[]): Decimal {
  let total = ZERO;
  let peak = ZERO;
  let dip = ZERO;
  for (const v of values) {
    total = total.plus(v);
    if (total.gt(peak)) peak = total;
    const fall = total.minus(peak);
    if (fall.lt(dip)) dip = fall;
  }
  return dip;
}

export interface Streaks {
  longestWin: number;
  longestLoss: number;
  /** The run the latest trade belongs to; breakeven ends a run and starts none. */
  current: { result: "win" | "loss"; length: number } | null;
}

/** Winning and losing runs over results in time order. */
export function streaks(results: readonly (TradeOutcome | null)[]): Streaks {
  let longestWin = 0;
  let longestLoss = 0;
  let run = null as { result: "win" | "loss"; length: number } | null;
  for (const r of results) {
    if (r === "win" || r === "loss") {
      run = run?.result === r ? { result: r, length: run.length + 1 } : { result: r, length: 1 };
      if (r === "win") longestWin = Math.max(longestWin, run.length);
      else longestLoss = Math.max(longestLoss, run.length);
    } else {
      run = null;
    }
  }
  return { longestWin, longestLoss, current: run };
}

/**
 * The histogram bin an R falls in, named by its lower edge: [k × width, (k + 1) × width) with
 * k = floor(r ÷ width). Every bin is the same width, and −1.00R lands in the bin starting at −1.
 */
export function rBin(r: DecimalInput, width: DecimalInput): Decimal {
  const w = dec(width);
  return dec(r).div(w).toDecimalPlaces(0, Decimal.ROUND_FLOOR).times(w);
}
