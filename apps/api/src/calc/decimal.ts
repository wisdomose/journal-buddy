import { Decimal } from "decimal.js";

/**
 * The calculation module's own Decimal: every operation rounds to 28 significant digits, half-even
 * (spec/calc-cases headers). The Android copy uses MathContext(28, HALF_EVEN) for the same reason.
 * A separate constructor, so nothing else in the process can change these settings.
 */
export const Dec = Decimal.clone({ precision: 28, rounding: Decimal.ROUND_HALF_EVEN, toExpNeg: -30, toExpPos: 40 });
export type Dec = Decimal;

/** Inputs arrive as strings (JSON, Postgres numeric) or as decimals already; never as JS numbers. */
export type DecimalInput = string | Decimal;

export const dec = (value: DecimalInput): Decimal => new Dec(value);
export const ZERO = new Dec(0);
export const ONE = new Dec(1);
export const MINUS_ONE = new Dec(-1);
export const HUNDRED = new Dec(100);

/** Money: half-even to 2 decimals, for display and storage of P&L, risk and equity. */
export const roundMoney = (x: Decimal): Decimal => x.toDecimalPlaces(2, Decimal.ROUND_HALF_EVEN);
/** R multiples: half-even to 2 decimals. */
export const roundR = (x: Decimal): Decimal => x.toDecimalPlaces(2, Decimal.ROUND_HALF_EVEN);
/** Pips: half-even to 1 decimal. */
export const roundPips = (x: Decimal): Decimal => x.toDecimalPlaces(1, Decimal.ROUND_HALF_EVEN);
/** Exchange rates as stored on a trade: half-even to 10 significant digits. */
export const roundRate = (x: Decimal): Decimal => x.toSignificantDigits(10, Decimal.ROUND_HALF_EVEN);
