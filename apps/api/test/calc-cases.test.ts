import { readdirSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import type { Decimal } from "decimal.js";
import { describe, expect, it } from "vitest";
import {
  chooseRate,
  cumulative,
  rBin,
  resultOf,
  streaks,
  summarize,
  worstDip,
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
import { equityTimeline } from "../src/trades/equity-timeline.js";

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
    expectDecimal(pipsBetween(i.entry, i.stop, i.pip_size), e.stop_pips, "stop_pips");
    expectDecimal(plannedR({ direction: i.direction, entry: i.entry, stopInitial: i.stop, target: i.target }), e.planned_r, "planned_r");
    // risk_pct is the app's Log trade preview only (PreviewTest); the API has no such figure.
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
    // The server's many-instants form (rule breaks) must agree with it.
    if (i.as_of != null) {
      const timeline = equityTimeline({
        startingBalance: i.starting_balance,
        trades: i.trades.map((t: any) => ({ status: t.status, closedAt: t.closed_at, netPnl: t.net_pnl })),
        transactions: i.transactions,
      });
      expectDecimal(timeline(i.as_of), e.equity, "equity");
    }
  },
  "fx-rates": (i, e) => {
    const chosen = chooseRate(i.rates, i.from, i.to, i.on);
    expectDecimal(chosen?.rate ?? null, e.rate, "rate");
    expect(chosen?.date ?? null).toBe(e.date);
  },
  "effective-rules": (i, e) => {
    expect(effectiveRules(i.base, i.changes.map(toChange))).toEqual(e.rules.map(toEffective));
  },
  analytics: (i, e) => {
    const trades = i.trades.map((t: any) => ({ realizedR: t.realized_r, netPnl: t.net_pnl, ...("money" in t ? { money: t.money } : {}), pips: t.pips }));
    expect(trades.map(resultOf)).toEqual(e.results);
    const s = summarize(trades);
    expect([s.trades, s.wins, s.losses, s.breakeven, s.withR]).toEqual([e.trades, e.wins, e.losses, e.breakeven, e.with_r]);
    expectDecimal(s.winRate, e.win_rate, "win_rate");
    expectDecimal(s.netR, e.net_r, "net_r");
    expectDecimal(s.avgR, e.avg_r, "avg_r");
    expectDecimal(s.avgWinR, e.avg_win_r, "avg_win_r");
    expectDecimal(s.avgLossR, e.avg_loss_r, "avg_loss_r");
    expectDecimal(s.profitFactor, e.profit_factor, "profit_factor");
    expectDecimal(s.netMoney, e.net_money, "net_money");
    expectDecimal(s.expectancyMoney, e.expectancy_money, "expectancy_money");
    expect(s.unconvertedTrades).toBe(e.unconverted_trades);
    expectDecimal(s.netPips, e.net_pips, "net_pips");
    expectDecimal(s.expectancyPips, e.expectancy_pips, "expectancy_pips");
    const rs = trades.flatMap((t: any) => (t.realizedR == null ? [] : [t.realizedR]));
    const cum = cumulative(rs);
    expect(cum.length).toBe(e.cumulative_r.length);
    cum.forEach((v, k) => expectDecimal(v, e.cumulative_r[k], `cumulative_r[${k}]`));
    expectDecimal(worstDip(rs), e.worst_dip, "worst_dip");
    const st = streaks(trades.map(resultOf));
    expect({ longest_win: st.longestWin, longest_loss: st.longestLoss, current: st.current }).toEqual(e.streaks);
    i.bins.forEach((b: any, k: number) => expectDecimal(rBin(b.r, b.width), e.bins[k], `bin[${k}]`));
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

describe("equityTimeline", () => {
  it("gives equity()'s answer at every instant, ties and unsorted input included", () => {
    const hour = (h: number) => new Date(Date.UTC(2026, 11, 1) + h * 3600_000).toISOString();
    const trades = [5, 1, 3, 3, 8, 2].map((h, i) => ({ status: i === 5 ? ("open" as const) : ("closed" as const), closedAt: i === 5 ? null : hour(h), netPnl: i === 5 ? null : `${(i - 2) * 123.45}` }));
    const transactions = [
      { kind: "deposit" as const, amount: "1000", at: hour(3) },
      { kind: "withdrawal" as const, amount: "250.5", at: hour(0) },
      { kind: "deposit" as const, amount: "0.01", at: hour(9) },
    ];
    const timeline = equityTimeline({ startingBalance: "5000", trades, transactions });
    for (let h = -1; h <= 10; h += 0.5) {
      expect(timeline(hour(h)).toString()).toBe(equity({ startingBalance: "5000", trades, transactions, asOf: hour(h) }).toString());
    }
  });
});
