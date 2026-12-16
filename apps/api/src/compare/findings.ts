import { Decimal } from "decimal.js";
import { dec } from "../calc/index.js";

/** What a finding needs from a Compare item. */
export interface FindingItem {
  ref: string;
  name: string;
  variantStatus: "main" | "testing" | "retired" | null;
  decideAfterTrades: number | null;
  trades: number;
  winRate: string | null;
  avgR: string | null;
  worstDipR: string;
  rulesFollowedPct: string | null;
}

export interface Finding {
  kind: "higher_avg_r" | "smaller_dip" | "higher_win_rate" | "more_rules_followed" | "small_sample" | "no_trades";
  item: string;
  other: string | null;
  value: string | null;
  otherValue: string | null;
  text: string;
}

/** +1.1R, −1.0R (a real minus sign, as the designs write it). */
export const formatR = (value: string) => {
  const d = dec(value).toDecimalPlaces(1, Decimal.ROUND_HALF_EVEN);
  return `${d.isNegative() && !d.isZero() ? "−" : d.isZero() ? "" : "+"}${d.abs().toFixed(1)}R`;
};
const formatPct = (value: string) => `${dec(value).toDecimalPlaces(0, Decimal.ROUND_HALF_EVEN).toFixed(0)}%`;

/**
 * Plain findings from fixed rules (PLAN.md §7), never a model. For average R, worst dip, win rate
 * and rules followed: the leader against the runner-up, when one is strictly ahead. Then each
 * testing variant short of its sample-size goal, and each item with no trades. Short, as AGENTS.md
 * asks; `kind` and the values let the app word them itself.
 */
export function compareFindings(items: readonly FindingItem[]): Finding[] {
  const findings: Finding[] = [];
  const traded = items.filter((i) => i.trades > 0);
  const lead = (
    kind: Finding["kind"],
    label: string,
    value: (i: FindingItem) => string | null,
    format: (v: string) => string,
  ) => {
    const ranked = traded.filter((i) => value(i) != null).sort((a, b) => dec(value(b)!).comparedTo(dec(value(a)!)));
    if (ranked.length < 2) return;
    const [first, second] = [ranked[0]!, ranked[1]!];
    if (!dec(value(first)!).gt(value(second)!)) return;
    findings.push({
      kind,
      item: first.ref,
      other: second.ref,
      value: value(first),
      otherValue: value(second),
      text: `${label}: ${first.name}, ${format(value(first)!)} vs ${format(value(second)!)}`,
    });
  };
  lead("higher_avg_r", "Higher average R", (i) => i.avgR, formatR);
  lead("smaller_dip", "Smaller worst dip", (i) => i.worstDipR, formatR);
  lead("higher_win_rate", "Higher win rate", (i) => i.winRate, formatPct);
  lead("more_rules_followed", "More rules followed", (i) => i.rulesFollowedPct, formatPct);
  for (const i of items) {
    if (i.trades === 0) {
      findings.push({ kind: "no_trades", item: i.ref, other: null, value: "0", otherValue: null, text: `${i.name}: no trades` });
    } else if (i.variantStatus === "testing" && i.decideAfterTrades != null && i.trades < i.decideAfterTrades) {
      findings.push({
        kind: "small_sample",
        item: i.ref,
        other: null,
        value: String(i.trades),
        otherValue: String(i.decideAfterTrades),
        text: `${i.name}: ${i.trades} of ${i.decideAfterTrades} trades so far`,
      });
    }
  }
  return findings;
}
