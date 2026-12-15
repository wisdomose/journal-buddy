import type { Decimal } from "decimal.js";
import { dec, type DecimalInput, ONE, roundRate } from "./decimal.js";
import { type InstantInput, toInstant } from "./time.js";

/** A stored Frankfurter row: 1 `base` = `rate` `quote` on `date` (YYYY-MM-DD). */
export interface FxRow {
  date: string;
  base: string;
  quote: string;
  rate: DecimalInput;
}

export interface ChosenRate {
  /** To 10 significant digits: the value stored on the trade as fx_rate_used. */
  rate: Decimal;
  /** The date the rate came from; null when no conversion was needed. */
  date: string | null;
}

/** Stablecoins priced as dollars. The plan names USDT only. */
const normalise = (ccy: string): string => {
  const upper = ccy.toUpperCase();
  return upper === "USDT" ? "USD" : upper;
};

/** Cross currencies, in the order they are tried. Frankfurter rows are EUR-based. */
const PIVOTS = ["EUR", "USD"] as const;

/** The date whose rate converts a trade's money: the UTC calendar date it was opened. */
export function rateDate(openedAt: InstantInput): string {
  return toInstant(openedAt).toString().slice(0, 10);
}

/**
 * The rate converting `from` into `to` on `on` (PLAN.md §5): 1 for the same currency (USDT = USD);
 * otherwise the latest date on or before `on` where the pair resolves, every leg from that date —
 * a row, the inverse of a row, a cross through EUR, then through USD. null when nothing resolves.
 */
export function chooseRate(rows: readonly FxRow[], from: string, to: string, on: string): ChosenRate | null {
  const a = normalise(from);
  const b = normalise(to);
  if (a === b) return { rate: ONE, date: null };

  const byDate = new Map<string, Map<string, Decimal>>();
  for (const row of rows) {
    if (row.date > on) continue;
    let day = byDate.get(row.date);
    if (!day) byDate.set(row.date, (day = new Map<string, Decimal>()));
    day.set(`${normalise(row.base)}/${normalise(row.quote)}`, dec(row.rate));
  }

  for (const date of [...byDate.keys()].sort().reverse()) {
    const rate = resolve(byDate.get(date)!, a, b);
    if (rate) return { rate: roundRate(rate), date };
  }
  return null;
}

/** One leg on one date: a row, or the inverse of a row. */
function leg(day: Map<string, Decimal>, from: string, to: string): Decimal | null {
  if (from === to) return ONE;
  const direct = day.get(`${from}/${to}`);
  if (direct) return direct;
  const inverse = day.get(`${to}/${from}`);
  return inverse && !inverse.isZero() ? ONE.div(inverse) : null;
}

function resolve(day: Map<string, Decimal>, from: string, to: string): Decimal | null {
  const direct = leg(day, from, to);
  if (direct) return direct;
  for (const pivot of PIVOTS) {
    // pivot → to ÷ pivot → from
    const toLeg = leg(day, pivot, to);
    const fromLeg = leg(day, pivot, from);
    if (toLeg && fromLeg && !fromLeg.isZero()) return toLeg.div(fromLeg);
  }
  return null;
}
