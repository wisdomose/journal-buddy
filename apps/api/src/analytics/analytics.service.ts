import { Inject, Injectable } from "@nestjs/common";
import { and, eq, inArray } from "drizzle-orm";
import { Temporal } from "temporal-polyfill";
import { dec, RULE_BREAK_KINDS, type RuleBreakKind, rBin, type Session, streaks, summarize, worstDip } from "../calc/index.js";
import { DATABASE, type Database } from "../db/client.js";
import { setups, tradeRuleChecks } from "../db/schema/index.js";
import type { UserSettingsRow } from "../settings/settings.service.js";
import type {
  Breakdown,
  BreakdownGroupDto,
  DistributionDto,
  EquityPointDto,
  GroupStatsDto,
  MistakesDto,
  StreaksDto,
  SummaryDto,
} from "./analytics.dto.js";
import { type AmountsDto, amountsOf, AmountsTotal, closedResults, type JournalTrade, type UnitsDto } from "./journal-data.js";

export const unitsOf = (s: UserSettingsRow): UnitsDto => ({ displayUnit: s.displayUnit, currency: s.baseCurrency });

const SESSION_ORDER: Session[] = ["asia", "london", "overlap", "new_york"];

const str = (v: { toFixed: (n: number) => string } | null, places: number) => (v == null ? null : v.toFixed(places));

/** Closed trades in the order they closed (ties by id). */
export function inClosingOrder(list: readonly JournalTrade[]): JournalTrade[] {
  return list
    .filter((t) => t.status === "closed" && t.closedAt != null)
    .sort((a, b) => a.closedAt!.getTime() - b.closedAt!.getTime() || (a.id < b.id ? -1 : 1));
}

/** Counts, win rate, average R, profit factor and net of a group of trades. */
export function groupStats(list: readonly JournalTrade[]): GroupStatsDto {
  const s = summarize(closedResults(list));
  return {
    trades: s.trades,
    wins: s.wins,
    losses: s.losses,
    breakeven: s.breakeven,
    winRate: str(s.winRate, 1),
    avgR: str(s.avgR, 2),
    profitFactor: str(s.profitFactor, 2),
    net: amountsOf(list),
  };
}

export function streaksOf(closed: readonly JournalTrade[]): StreaksDto {
  return streaks(closed.map((t) => t.result));
}

/**
 * One point per closed trade: the running total, and the running total of the trades that broke no
 * rule. A trade no rate converts adds nothing to the money and is counted in unconvertedTrades.
 */
export function equityCurve(closed: readonly JournalTrade[]): EquityPointDto[] {
  const total = new AmountsTotal();
  const clean = new AmountsTotal();
  return closed.map((t) => {
    total.add(t);
    if (t.ruleBreaks.length === 0) clean.add(t);
    return { tradeId: t.id, closedAt: t.closedAt!.toISOString(), day: t.day, total: total.dto(), rulesFollowed: clean.dto() };
  });
}

/** Everything GET /analytics/summary answers, for a set of trades (also the dashboard and reports). */
export function summaryOf(list: readonly JournalTrade[], settings: UserSettingsRow, period: { from: string | null; to: string | null }): SummaryDto {
  const closed = inClosingOrder(list);
  const s = summarize(closedResults(closed));
  const rs = closed.flatMap((t) => (t.realizedR == null ? [] : [t.realizedR]));
  const breakCounts = new Map<RuleBreakKind, number>();
  for (const t of list) for (const k of t.ruleBreaks) breakCounts.set(k as RuleBreakKind, (breakCounts.get(k as RuleBreakKind) ?? 0) + 1);
  return {
    units: unitsOf(settings),
    period,
    trades: s.trades,
    openTrades: list.filter((t) => t.status === "open").length,
    wins: s.wins,
    losses: s.losses,
    breakeven: s.breakeven,
    winRate: str(s.winRate, 1),
    avgR: str(s.avgR, 2),
    avgWinR: str(s.avgWinR, 2),
    avgLossR: str(s.avgLossR, 2),
    profitFactor: str(s.profitFactor, 2),
    expectancy: { r: str(s.avgR, 2), money: str(s.expectancyMoney, 2), pips: str(s.expectancyPips, 1) },
    net: { r: s.netR.toFixed(2), money: s.netMoney.toFixed(2), pips: s.netPips.toFixed(1), unconvertedTrades: s.unconvertedTrades },
    ifRulesFollowed: amountsOf(closed.filter((t) => t.ruleBreaks.length === 0)),
    ruleBroken: list.filter((t) => t.ruleBreaks.length > 0).length,
    ruleBreaks: RULE_BREAK_KINDS.flatMap((kind) => (breakCounts.get(kind) ? [{ kind, trades: breakCounts.get(kind)! }] : [])),
    worstDipR: worstDip(rs).toFixed(2),
    streaks: streaksOf(closed),
    equityCurve: equityCurve(closed),
  };
}

const byNetR = (a: { net: AmountsDto }, b: { net: AmountsDto }) => dec(b.net.r).comparedTo(dec(a.net.r));
const costliestFirst = (a: { net: AmountsDto }, b: { net: AmountsDto }) => dec(a.net.r).comparedTo(dec(b.net.r));

/** The groups of GET /analytics/breakdown. Weekday and hour are the opening time on the user's clock. */
export function breakdownOf(list: readonly JournalTrade[], by: Breakdown, timeZone: string): BreakdownGroupDto[] {
  const groups = new Map<string, JournalTrade[]>();
  const keyOf = (t: JournalTrade): string | null => {
    const zoned = () => Temporal.Instant.fromEpochMilliseconds(t.openedAt.getTime()).toZonedDateTimeISO(timeZone);
    switch (by) {
      case "session": return t.session ?? "none";
      case "setup": return t.setupId;
      case "variant": return t.variantId;
      case "instrument": return t.instrumentId;
      case "weekday": return String(zoned().dayOfWeek);
      case "hour": return String(zoned().hour);
      case "direction": return t.direction;
    }
  };
  for (const t of list) {
    if (t.status !== "closed") continue;
    const key = keyOf(t);
    if (key == null) continue;
    groups.set(key, [...(groups.get(key) ?? []), t]);
  }
  const group = (key: string): BreakdownGroupDto => {
    const members = groups.get(key) ?? [];
    const first = members[0];
    const name = by === "setup" ? (first?.setupName ?? null) : by === "variant" ? (first?.variantName ?? null) : by === "instrument" ? (first?.symbol ?? null) : null;
    return {
      key,
      name,
      setupName: by === "variant" ? (first?.setupName ?? null) : null,
      variantKey: by === "variant" ? (first?.variantKey ?? null) : null,
      ...groupStats(members),
    };
  };
  const fixed = (keys: string[]) => keys.map(group);
  switch (by) {
    case "session":
      // In the order of the day: Asia, London, the overlap, New York.
      return fixed([...SESSION_ORDER, ...(groups.has("none") ? ["none"] : [])]);
    case "weekday":
      return fixed(["1", "2", "3", "4", "5", "6", "7"]);
    case "hour":
      return fixed(Array.from({ length: 24 }, (_, h) => String(h)));
    case "direction":
      return fixed(["long", "short"]);
    default:
      return [...groups.keys()].map(group).sort((a, b) => byNetR(a, b) || a.key.localeCompare(b.key));
  }
}

/** Closed trades by R, binned at `width` (calc rBin), every bin from the lowest to the highest. */
export function distributionOf(list: readonly JournalTrade[], width: string): DistributionDto {
  const closed = list.filter((t) => t.status === "closed");
  const withR = closed.filter((t) => t.realizedR != null);
  const counts = new Map<string, number>();
  let lo: ReturnType<typeof dec> | null = null;
  let hi: ReturnType<typeof dec> | null = null;
  for (const t of withR) {
    const bin = rBin(t.realizedR!, width);
    const key = bin.toString();
    counts.set(key, (counts.get(key) ?? 0) + 1);
    if (lo == null || bin.lt(lo)) lo = bin;
    if (hi == null || bin.gt(hi)) hi = bin;
  }
  const bins: { r: string; trades: number }[] = [];
  if (lo != null && hi != null) {
    const steps = hi.minus(lo).div(width).toNumber();
    if (steps <= 2000) {
      for (let i = 0; i <= steps; i++) {
        const key = lo.plus(dec(width).times(i)).toString();
        bins.push({ r: key, trades: counts.get(key) ?? 0 });
      }
    } else {
      // A spread too wide to draw bin by bin: only the bins that have trades.
      for (const [r, trades] of [...counts.entries()].sort((a, b) => dec(a[0]).comparedTo(dec(b[0])))) bins.push({ r, trades });
    }
  }
  return { width, trades: withR.length, withoutR: closed.length - withR.length, bins };
}

@Injectable()
export class AnalyticsService {
  constructor(@Inject(DATABASE) private readonly db: Database) {}

  /** Mistake tags, rule breaks and skipped checklist rules on closed trades, with what each cost. */
  async mistakes(userId: string, list: readonly JournalTrade[], tagNames: Map<string, { kind: string; name: string }>, units: UnitsDto): Promise<MistakesDto> {
    const closed = list.filter((t) => t.status === "closed");
    const byTag = new Map<string, JournalTrade[]>();
    for (const t of closed) {
      for (const id of t.tagIds) {
        if (tagNames.get(id)?.kind !== "mistake") continue;
        byTag.set(id, [...(byTag.get(id) ?? []), t]);
      }
    }
    const byBreak = new Map<string, JournalTrade[]>();
    for (const t of closed) for (const k of t.ruleBreaks) byBreak.set(k, [...(byBreak.get(k) ?? []), t]);

    const skipped: MistakesDto["skippedRules"] = [];
    const ids = closed.filter((t) => t.setupId != null).map((t) => t.id);
    if (ids.length) {
      const byId = new Map(closed.map((t) => [t.id, t]));
      const rows: { tradeId: string; kind: "entry" | "skip"; text: string }[] = [];
      for (let i = 0; i < ids.length; i += 5000) {
        rows.push(
          ...(await this.db
            .select({ tradeId: tradeRuleChecks.tradeId, kind: tradeRuleChecks.ruleKind, text: tradeRuleChecks.ruleText })
            .from(tradeRuleChecks)
            .where(and(inArray(tradeRuleChecks.tradeId, ids.slice(i, i + 5000)), eq(tradeRuleChecks.followed, false)))),
        );
      }
      const groups = new Map<string, { setupId: string; kind: "entry" | "skip"; text: string; trades: JournalTrade[] }>();
      for (const r of rows) {
        const t = byId.get(r.tradeId)!;
        const key = `${t.setupId}\u0000${r.kind}\u0000${r.text}`;
        const g = groups.get(key) ?? { setupId: t.setupId!, kind: r.kind, text: r.text, trades: [] };
        g.trades.push(t);
        groups.set(key, g);
      }
      const names = new Map(
        groups.size
          ? (await this.db.select({ id: setups.id, name: setups.name }).from(setups).where(inArray(setups.id, [...new Set([...groups.values()].map((g) => g.setupId))]))).map((s) => [s.id, s.name])
          : [],
      );
      for (const g of groups.values()) {
        skipped.push({ setupId: g.setupId, setupName: names.get(g.setupId) ?? "", kind: g.kind, text: g.text, trades: g.trades.length, net: amountsOf(g.trades) });
      }
    }
    return {
      units,
      tags: [...byTag.entries()]
        .map(([tagId, trades]) => ({ tagId, name: tagNames.get(tagId)!.name, trades: trades.length, net: amountsOf(trades) }))
        .sort((a, b) => costliestFirst(a, b) || a.name.localeCompare(b.name)),
      ruleBreaks: [...byBreak.entries()]
        .map(([kind, trades]) => ({ kind: kind as RuleBreakKind, trades: trades.length, net: amountsOf(trades) }))
        .sort((a, b) => costliestFirst(a, b) || a.kind.localeCompare(b.kind)),
      skippedRules: skipped.sort((a, b) => costliestFirst(a, b) || a.text.localeCompare(b.text)),
    };
  }
}
