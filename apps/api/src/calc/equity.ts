import type { Decimal } from "decimal.js";
import { Temporal } from "temporal-polyfill";
import { dec, type DecimalInput, roundMoney } from "./decimal.js";
import { type InstantInput, toInstant } from "./time.js";

export interface EquityTrade {
  status: "open" | "closed";
  closedAt: InstantInput | null;
  netPnl: DecimalInput | null;
}

export interface EquityTransaction {
  kind: "deposit" | "withdrawal";
  amount: DecimalInput;
  at: InstantInput;
}

/**
 * starting balance + Σ net P&L of closed trades + Σ deposits − Σ withdrawals, as money. With `asOf`,
 * only what happened at or before that instant counts (an account's equity when a trade opened).
 */
export function equity(a: {
  startingBalance: DecimalInput;
  trades: readonly EquityTrade[];
  transactions: readonly EquityTransaction[];
  asOf?: InstantInput | null;
}): Decimal {
  const asOf = a.asOf == null ? null : toInstant(a.asOf);
  const counts = (at: InstantInput) => asOf == null || Temporal.Instant.compare(toInstant(at), asOf) <= 0;

  let total = dec(a.startingBalance);
  for (const t of a.trades) {
    if (t.status !== "closed" || t.closedAt == null || t.netPnl == null || !counts(t.closedAt)) continue;
    total = total.plus(t.netPnl);
  }
  for (const tx of a.transactions) {
    if (!counts(tx.at)) continue;
    total = tx.kind === "deposit" ? total.plus(tx.amount) : total.minus(tx.amount);
  }
  return roundMoney(total);
}
