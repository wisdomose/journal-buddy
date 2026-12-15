import { readdirSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import type { Decimal } from "decimal.js";
import { describe, expect, it } from "vitest";
import {
  chooseRate,
  effectiveRules,
  equity,
  type Exit,
  grossPnl,
  netPnl,
  pipsBetween,
  plannedR,
  positionSize,
  realizedR,
  resultPips,
  riskAmount,
  riskMoney,
  roundMoney,
  ruleBreaks,
  sessionAt,
  stopDistance,
  tradingDay,
} from "../src/calc/index.js";

/**
 * Runs every case in spec/calc-cases against the calculation module. The Android unit tests read
 * the same files (the ones whose `platforms` include "android"). Expected values live only there.
 */
const casesDir = fileURLToPath(new URL("../../../spec/calc-cases/", import.meta.url));

interface CaseFile {
  area: string;
  platforms: string[];
  rounding: Record<string, string>;
  cases: { name: string; input: any; expected: any }[];
}

/** Decimals compare by value, so "1.085" equals "1.0850"; rounding is what the cases pin down. */
function expectDecimal(actual: Decimal | null, expected: string | null, label: string) {
  if (expected === null) {
    expect(actual, label).toBeNull();
    return;
  }
  expect(actual, label).not.toBeNull();
  expect(actual!.eq(expected), `${label}: got ${actual!.toString()}, expected ${expected}`).toBe(true);
}

const exits = (list: { price: string; size: string }[]): Exit[] => list;

const runners: Record<string, (input: any, expected: any) => void> = {
  "position-size": (i, e) => {
    const money = riskMoney({ equity: i.equity, riskMode: i.risk_mode, riskValue: i.risk_value });
    expectDecimal(roundMoney(money), e.risk_money, "risk_money");
    const size = positionSize({ riskMoney: money, entry: i.entry, stop: i.stop, contractSize: i.contract_size, rate: i.rate, sizeStep: i.size_step });
    expectDecimal(size, e.size, "size");
    const amount = size == null ? null : riskAmount({ entry: i.entry, stop: i.stop, size, contractSize: i.contract_size, rate: i.rate });
    expectDecimal(amount, e.risk_amount, "risk_amount");
  },
  "r-multiples": (i, e) => {
    expectDecimal(stopDistance(i.entry, i.stop_initial), e.stop_distance, "stop_distance");
    expectDecimal(plannedR({ direction: i.direction, entry: i.entry, stopInitial: i.stop_initial, target: i.target }), e.planned_r, "planned_r");
    expectDecimal(realizedR({ direction: i.direction, entry: i.entry, stopInitial: i.stop_initial, exits: exits(i.exits) }), e.realized_r, "realized_r");
  },
  pips: (i, e) => {
    expectDecimal(i.stop == null ? null : pipsBetween(i.entry, i.stop, i.pip_size), e.stop_pips, "stop_pips");
    expectDecimal(i.target == null ? null : pipsBetween(i.entry, i.target, i.pip_size), e.target_pips, "target_pips");
    expectDecimal(
      i.exit == null ? null : resultPips({ direction: i.direction, entry: i.entry, exit: i.exit, pipSize: i.pip_size }),
      e.result_pips,
      "result_pips",
    );
  },
  pnl: (i, e) => {
    const gross = grossPnl({ direction: i.direction, entry: i.entry, exits: exits(i.exits), contractSize: i.contract_size, rate: i.rate });
    expectDecimal(gross, e.gross_pnl, "gross_pnl");
    expectDecimal(netPnl({ grossPnl: gross, commission: i.commission, swapFunding: i.swap_funding, brokerPnl: i.broker_pnl }), e.net_pnl, "net_pnl");
  },
  sessions: (i, e) => {
    expect(sessionAt(i.at)).toBe(e.session);
  },
  "trading-day": (i, e) => {
    expect(tradingDay(i.at, i.timezone)).toBe(e.trading_day);
  },
  equity: (i, e) => {
    const result = equity({
      startingBalance: i.starting_balance,
      trades: i.trades.map((t: any) => ({ status: t.status, closedAt: t.closed_at, netPnl: t.net_pnl })),
      transactions: i.transactions,
      asOf: i.as_of,
    });
    expectDecimal(result, e.equity, "equity");
  },
  "fx-rates": (i, e) => {
    const chosen = chooseRate(i.rates, i.from, i.to, i.on);
    expectDecimal(chosen?.rate ?? null, e.rate, "rate");
    expect(chosen?.date ?? null).toBe(e.date);
  },
  "effective-rules": (i, e) => {
    expect(effectiveRules(i.base, i.changes.map(toChange))).toEqual(e.rules.map(toEffective));
  },
  "rule-breaks": (i, e) => {
    const result = ruleBreaks({
      timeZone: i.timezone,
      setup: i.setup && toLimits(i.setup),
      variant: i.variant && toLimits(i.variant),
      rules: effectiveRules(i.rules.base, i.rules.changes.map(toChange)),
      trade: {
        id: i.trade.id,
        accountId: i.trade.account_id,
        setupId: i.trade.setup_id,
        openedAt: i.trade.opened_at,
        riskAmount: i.trade.risk_amount,
        equityAtOpen: i.trade.equity_at_open,
        ruleChecks: i.trade.rule_checks.map((c: any) => ({
          setupRuleId: c.setup_rule_id,
          variantRuleChangeId: c.variant_rule_change_id,
          followed: c.followed,
        })),
      },
      otherTrades: i.other_trades.map((t: any) => ({
        id: t.id,
        accountId: t.account_id,
        setupId: t.setup_id,
        openedAt: t.opened_at,
        closedAt: t.closed_at,
        realizedR: t.realized_r,
      })),
    });
    expect(result.breaks).toEqual(e.breaks);
    expect(result.uncheckedRules).toEqual(
      e.unchecked_rules.map((r: any) => ({ setupRuleId: r.setup_rule_id, variantRuleChangeId: r.variant_rule_change_id })),
    );
  },
};

function toChange(c: any) {
  return { id: c.id, setupRuleId: c.setup_rule_id, action: c.action, kind: c.kind, text: c.text, position: c.position };
}
function toEffective(r: any) {
  return { setupRuleId: r.setup_rule_id, variantRuleChangeId: r.variant_rule_change_id, kind: r.kind, text: r.text, position: r.position };
}
function toLimits(l: any) {
  return {
    riskMode: l.risk_mode,
    riskValue: l.risk_value,
    dailyLossStopR: l.daily_loss_stop_r,
    maxTradesPerDay: l.max_trades_per_day,
    cooloffMinutes: l.cooloff_minutes,
  };
}

const files = readdirSync(casesDir)
  .filter((f) => f.endsWith(".json"))
  .sort()
  .map((f) => ({ file: f, data: JSON.parse(readFileSync(`${casesDir}${f}`, "utf8")) as CaseFile }));

describe("spec/calc-cases", () => {
  it("has case files, each with a rounding header and a runner here", () => {
    expect(files.length).toBeGreaterThan(0);
    for (const { file, data } of files) {
      expect(data.rounding, file).toBeTypeOf("object");
      expect(data.platforms, file).toContain("api");
      expect(runners[data.area], `no runner for area "${data.area}" (${file})`).toBeTypeOf("function");
      expect(data.cases.length, file).toBeGreaterThan(0);
    }
  });

  for (const { file, data } of files) {
    describe(`${file}`, () => {
      for (const c of data.cases) {
        it(c.name, () => runners[data.area]!(c.input, c.expected));
      }
    });
  }
});
