import type { Decimal } from "decimal.js";
import { dec, type DecimalInput, HUNDRED, MINUS_ONE, ONE, roundMoney, roundPips, roundR, ZERO } from "./decimal.js";

/**
 * Per-trade formulas (PLAN.md §5). The order of operations is the one written in the
 * spec/calc-cases headers, so that the Android copy rounds at the same steps.
 */

export const DIRECTIONS = ["long", "short"] as const;
export type Direction = (typeof DIRECTIONS)[number];
export const RISK_MODES = ["pct", "amount"] as const;
export type RiskMode = (typeof RISK_MODES)[number];

export interface Exit {
  price: DecimalInput;
  size: DecimalInput;
}

const sign = (direction: Direction): Decimal => (direction === "long" ? ONE : MINUS_ONE);

/** |entry − stop|. */
export function stopDistance(entry: DecimalInput, stop: DecimalInput): Decimal {
  return dec(entry).minus(stop).abs();
}

/** dir × (target − entry) ÷ stop_distance, to 2 decimals; null without a target or a stop distance. */
export function plannedR(t: {
  direction: Direction;
  entry: DecimalInput;
  stopInitial: DecimalInput;
  target: DecimalInput | null;
}): Decimal | null {
  const distance = stopDistance(t.entry, t.stopInitial);
  if (t.target == null || distance.isZero()) return null;
  return roundR(sign(t.direction).times(dec(t.target).minus(t.entry)).div(distance));
}

/** Σ(price × size) ÷ Σ size over the exits in the order given; null without exits. */
export function averageExit(exits: readonly Exit[]): Decimal | null {
  if (exits.length === 0) return null;
  let weighted = ZERO;
  let size = ZERO;
  for (const exit of exits) {
    weighted = weighted.plus(dec(exit.price).times(exit.size));
    size = size.plus(exit.size);
  }
  return size.isZero() ? null : weighted.div(size);
}

/**
 * dir × (average exit − entry) ÷ stop_distance, to 2 decimals. Measured against the first stop set
 * on the trade (stop_price_initial), never a stop moved later. Ignores fees.
 */
export function realizedR(t: {
  direction: Direction;
  entry: DecimalInput;
  stopInitial: DecimalInput;
  exits: readonly Exit[];
}): Decimal | null {
  const distance = stopDistance(t.entry, t.stopInitial);
  const exit = averageExit(t.exits);
  if (exit == null || distance.isZero()) return null;
  return roundR(sign(t.direction).times(exit.minus(t.entry)).div(distance));
}

/** What the trade may lose in account currency, unrounded: equity × % ÷ 100, or the fixed amount. */
export function riskMoney(r: { equity: DecimalInput; riskMode: RiskMode; riskValue: DecimalInput }): Decimal {
  return r.riskMode === "pct" ? dec(r.equity).times(r.riskValue).div(HUNDRED) : dec(r.riskValue);
}

/**
 * floor(risk_money ÷ (stop_distance × contract_size × rate) ÷ size_step) × size_step: the largest
 * size on the step that risks no more than risk_money. null when the stop is at the entry.
 */
export function positionSize(p: {
  riskMoney: DecimalInput;
  entry: DecimalInput;
  stop: DecimalInput;
  contractSize: DecimalInput;
  rate: DecimalInput;
  sizeStep: DecimalInput;
}): Decimal | null {
  const perUnit = stopDistance(p.entry, p.stop).times(p.contractSize).times(p.rate);
  if (perUnit.isZero()) return null;
  return dec(p.riskMoney).div(perUnit).div(p.sizeStep).floor().times(p.sizeStep);
}

/** stop_distance × size × contract_size × rate, as money. */
export function riskAmount(p: {
  entry: DecimalInput;
  stop: DecimalInput;
  size: DecimalInput;
  contractSize: DecimalInput;
  rate: DecimalInput;
}): Decimal {
  return roundMoney(stopDistance(p.entry, p.stop).times(p.size).times(p.contractSize).times(p.rate));
}

/** |to − from| ÷ pip_size, to 1 decimal: the pips shown next to stop and target. */
export function pipsBetween(from: DecimalInput, to: DecimalInput, pipSize: DecimalInput): Decimal {
  return roundPips(dec(to).minus(from).abs().div(pipSize));
}

/** dir × (exit − entry) ÷ pip_size, to 1 decimal: a result in pips. */
export function resultPips(p: { direction: Direction; entry: DecimalInput; exit: DecimalInput; pipSize: DecimalInput }): Decimal {
  return roundPips(sign(p.direction).times(dec(p.exit).minus(p.entry)).div(p.pipSize));
}

/** Σ over exits of dir × (exit − entry) × exit size × contract_size × rate, as money. */
export function grossPnl(p: {
  direction: Direction;
  entry: DecimalInput;
  exits: readonly Exit[];
  contractSize: DecimalInput;
  rate: DecimalInput;
}): Decimal {
  const dir = sign(p.direction);
  let total = ZERO;
  for (const exit of p.exits) {
    total = total.plus(dir.times(dec(exit.price).minus(p.entry)).times(exit.size).times(p.contractSize).times(p.rate));
  }
  return roundMoney(total);
}

/**
 * The broker's own P&L when an import carries one; otherwise rounded gross − commission + swap or
 * funding (commission is a positive cost; swap/funding is signed), as money.
 */
export function netPnl(p: {
  grossPnl: DecimalInput;
  commission: DecimalInput;
  swapFunding: DecimalInput;
  brokerPnl?: DecimalInput | null;
}): Decimal {
  if (p.brokerPnl != null) return roundMoney(dec(p.brokerPnl));
  return roundMoney(dec(p.grossPnl).minus(p.commission).plus(p.swapFunding));
}
