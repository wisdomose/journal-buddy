/**
 * The calculation module (PLAN.md §5): pure TypeScript, no IO, decimal.js for every number. It is the
 * final authority; the Android app keeps a copy of the preview formulas only, and both are held to
 * the cases in spec/calc-cases.
 */
export * from "./decimal.js";
export * from "./equity.js";
export * from "./fx.js";
export * from "./rules.js";
export * from "./time.js";
export * from "./trade.js";
export * from "./analytics.js";
