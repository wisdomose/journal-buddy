import type { Decimal } from "decimal.js";
import { dec, type DecimalInput, type EquityTrade, type EquityTransaction, type InstantInput, roundMoney, toInstant } from "../calc/index.js";

/**
 * The same equity as calc's `equity({…, asOf})` (held to it by the equity cases in test/calc-cases.test.ts), for many instants of one account: what counts is sorted
 * once and summed as it goes, so each lookup is a binary search instead of a pass over every trade.
 * Sums of money are exact at 28 significant digits, so the order of adding changes nothing.
 */
export function equityTimeline(a: {
  startingBalance: DecimalInput;
  trades: readonly EquityTrade[];
  transactions: readonly EquityTransaction[];
}): (asOf: InstantInput) => Decimal {
  const steps: { at: bigint; amount: Decimal }[] = [];
  for (const t of a.trades) {
    if (t.status !== "closed" || t.closedAt == null || t.netPnl == null) continue;
    steps.push({ at: toInstant(t.closedAt).epochNanoseconds, amount: dec(t.netPnl) });
  }
  for (const tx of a.transactions) {
    steps.push({ at: toInstant(tx.at).epochNanoseconds, amount: tx.kind === "deposit" ? dec(tx.amount) : dec(tx.amount).negated() });
  }
  steps.sort((x, y) => (x.at < y.at ? -1 : x.at > y.at ? 1 : 0));
  const times = steps.map((s) => s.at);
  const running: Decimal[] = [];
  let total = dec(a.startingBalance);
  for (const s of steps) {
    total = total.plus(s.amount);
    running.push(total);
  }
  const start = dec(a.startingBalance);
  return (asOf) => {
    const at = toInstant(asOf).epochNanoseconds;
    // The number of steps at or before `at`.
    let lo = 0;
    let hi = times.length;
    while (lo < hi) {
      const mid = (lo + hi) >> 1;
      if (times[mid]! <= at) lo = mid + 1;
      else hi = mid;
    }
    return roundMoney(lo === 0 ? start : running[lo - 1]!);
  };
}
