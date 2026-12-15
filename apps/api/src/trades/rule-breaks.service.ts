import { Inject, Injectable } from "@nestjs/common";
import { and, eq, inArray, isNull, or, type SQL, sql } from "drizzle-orm";
import { Temporal } from "temporal-polyfill";
import { type DayTrade, type EffectiveRule, type Limits, type RuleBreakKind, ruleBreaks, tradingDay } from "../calc/index.js";
import { equityTimeline } from "./equity-timeline.js";
import { inOrder } from "../common/in-order.js";
import { lockUser } from "../common/user-lock.js";
import { DATABASE, type Database, type Tx } from "../db/client.js";
import { accountTransactions, setups, setupVariants, tradeRuleChecks, trades, tradingAccounts } from "../db/schema/index.js";
import { SettingsService } from "../settings/settings.service.js";

/** Which trades to recompute: any trade matching one of the parts. */
export interface RecomputeScope {
  /** Trades of these (account, setup) pairs, only on `days` when given; trades with no setup break nothing and are only reset. */
  pairs?: { accountId: string; setupId: string | null }[];
  /** Trading days (YYYY-MM-DD in the user's zone) that limit `pairs`; omitted means every day. */
  days?: string[];
  /** Every trade of these setups. */
  setupIds?: string[];
  /** Every trade of these accounts. */
  accountIds?: string[];
  /** Every trade of the user. */
  all?: boolean;
}

/** Items grouped by a key, in their order. */
function groupBy<T>(items: readonly T[], key: (item: T) => string): Map<string, T[]> {
  const groups = new Map<string, T[]>();
  for (const item of items) {
    const k = key(item);
    const group = groups.get(k);
    if (group) group.push(item);
    else groups.set(k, [item]);
  }
  return groups;
}

/** The instant a trading day starts in `timeZone`, and the next day's start. */
export function dayBounds(day: string, timeZone: string): { start: Date; end: Date } {
  const date = Temporal.PlainDate.from(day);
  const start = date.toZonedDateTime({ timeZone }).toInstant();
  const end = date.add({ days: 1 }).toZonedDateTime({ timeZone }).toInstant();
  return { start: new Date(start.epochMilliseconds), end: new Date(end.epochMilliseconds) };
}

const limitsOf = (row: {
  riskMode: Limits["riskMode"];
  riskValue: string | null;
  dailyLossStopR: string | null;
  maxTradesPerDay: number | null;
  cooloffMinutes: number | null;
}): Limits => ({
  riskMode: row.riskMode,
  riskValue: row.riskValue,
  dailyLossStopR: row.dailyLossStopR,
  maxTradesPerDay: row.maxTradesPerDay,
  cooloffMinutes: row.cooloffMinutes,
});

/**
 * Keeps `trades.rule_breaks` true (PLAN.md §5): a trade's breaks depend on the other trades of its
 * setup in its account on its trading day, on its account's equity when it opened, on its setup's
 * and variant's limits and on its own rule checks. Whatever changes one of those recomputes the
 * trades it reaches. A trade is checked against its own checklist (the effective rules it was logged
 * against, snapshotted as its rule checks), so editing a setup's rules later never rewrites history.
 * Recomputing changes no version: rule breaks are derived, not something a client edits.
 *
 * Run it inside the transaction that made the change, after taking the user's lock
 * (common/user-lock.ts): it reads other trades, and only the lock keeps a parallel write from
 * changing them before this transaction commits.
 */
@Injectable()
export class RuleBreaksService {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(SettingsService) private readonly settings: SettingsService,
  ) {}

  async recompute(userId: string, scope: RecomputeScope, tx: Tx = this.db): Promise<void> {
    // Callers take it first; taking it here again is free, and keeps a forgotten one from racing.
    await lockUser(tx, userId);
    const timeZone = await this.settings.timeZone(userId, tx);

    const filters: SQL[] = [];
    if (!scope.all) {
      const any: SQL[] = [];
      if (scope.pairs?.length) {
        const pairs = or(
          ...scope.pairs.map((p) => and(eq(trades.accountId, p.accountId), p.setupId == null ? isNull(trades.setupId) : eq(trades.setupId, p.setupId))!),
        )!;
        const days = scope.days?.length
          ? or(
              ...scope.days.map((day) => {
                const { start, end } = dayBounds(day, timeZone);
                return sql`(${trades.openedAt} >= ${start.toISOString()}::timestamptz and ${trades.openedAt} < ${end.toISOString()}::timestamptz)`;
              }),
            )!
          : undefined;
        any.push(days ? and(pairs, days)! : pairs);
      }
      if (scope.setupIds?.length) any.push(inArray(trades.setupId, scope.setupIds));
      if (scope.accountIds?.length) any.push(inArray(trades.accountId, scope.accountIds));
      if (any.length === 0) return;
      filters.push(or(...any)!);
    }

    const targets = await tx
      .select({
        id: trades.id,
        accountId: trades.accountId,
        setupId: trades.setupId,
        variantId: trades.variantId,
        openedAt: trades.openedAt,
        riskAmount: trades.riskAmount,
        ruleBreaks: trades.ruleBreaks,
      })
      .from(trades)
      .where(and(eq(trades.userId, userId), isNull(trades.deletedAt), ...filters));
    if (targets.length === 0) return;

    // Everything the targets are judged by: their setups' other trades on the same days (any day
    // is fine to over-read), their accounts' equity inputs, limits, and their checklists.
    const accountIds = [...new Set(targets.map((t) => t.accountId))];
    const setupIds = [...new Set(targets.flatMap((t) => (t.setupId ? [t.setupId] : [])))];
    const variantIds = [...new Set(targets.flatMap((t) => (t.variantId ? [t.variantId] : [])))];
    const targetIds = targets.map((t) => t.id);

    const [accountRows, accountTrades, transactions, setupRows, variantRows, checks] = await inOrder([
      tx.select({ id: tradingAccounts.id, startingBalance: tradingAccounts.startingBalance }).from(tradingAccounts).where(inArray(tradingAccounts.id, accountIds)),
      tx
        .select({
          id: trades.id,
          accountId: trades.accountId,
          setupId: trades.setupId,
          status: trades.status,
          openedAt: trades.openedAt,
          closedAt: trades.closedAt,
          realizedR: trades.realizedR,
          netPnl: trades.netPnl,
        })
        .from(trades)
        .where(and(eq(trades.userId, userId), isNull(trades.deletedAt), inArray(trades.accountId, accountIds))),
      tx
        .select({ accountId: accountTransactions.accountId, kind: accountTransactions.kind, amount: accountTransactions.amount, at: accountTransactions.at })
        .from(accountTransactions)
        .where(inArray(accountTransactions.accountId, accountIds)),
      setupIds.length ? tx.select().from(setups).where(inArray(setups.id, setupIds)) : Promise.resolve([]),
      variantIds.length ? tx.select().from(setupVariants).where(inArray(setupVariants.id, variantIds)) : Promise.resolve([]),
      tx
        .select({
          tradeId: tradeRuleChecks.tradeId,
          setupRuleId: tradeRuleChecks.setupRuleId,
          variantRuleChangeId: tradeRuleChecks.variantRuleChangeId,
          ruleKind: tradeRuleChecks.ruleKind,
          ruleText: tradeRuleChecks.ruleText,
          followed: tradeRuleChecks.followed,
          id: tradeRuleChecks.id,
        })
        .from(tradeRuleChecks)
        .where(inArray(tradeRuleChecks.tradeId, targetIds)),
    ]);

    const setupsById = new Map(setupRows.map((s) => [s.id, s]));
    const variantsById = new Map(variantRows.map((v) => [v.id, v]));
    const checksByTrade = groupBy(checks, (c) => c.tradeId);

    // Each account's equity over time, built once (PLAN.md §5: a percentage limit reads the equity
    // when the trade opened).
    const tradesByAccount = groupBy(accountTrades, (t) => t.accountId);
    const transactionsByAccount = groupBy(transactions, (t) => t.accountId);
    const equityAt = new Map(
      accountRows.map((a) => [
        a.id,
        equityTimeline({ startingBalance: a.startingBalance, trades: tradesByAccount.get(a.id) ?? [], transactions: transactionsByAccount.get(a.id) ?? [] }),
      ]),
    );

    // The other trades of each setup, account and trading day, grouped once.
    const dayOf = new Map(accountTrades.map((t) => [t.id, tradingDay(t.openedAt, timeZone)]));
    const byPairDay = groupBy(
      accountTrades.filter((t) => t.setupId != null),
      (t) => `${t.accountId}/${t.setupId}/${dayOf.get(t.id)}`,
    );

    const changed: { id: string; breaks: RuleBreakKind[] }[] = [];
    for (const target of targets) {
      const setup = target.setupId ? setupsById.get(target.setupId) : undefined;
      let breaks: RuleBreakKind[] = [];
      if (setup) {
        const variant = target.variantId ? variantsById.get(target.variantId) : undefined;
        const checklist = (checksByTrade.get(target.id) ?? []).sort((a, b) => (a.id < b.id ? -1 : 1));
        const rules: EffectiveRule[] = checklist.map((c, i) => ({
          setupRuleId: c.setupRuleId,
          variantRuleChangeId: c.variantRuleChangeId,
          kind: c.ruleKind,
          text: c.ruleText,
          position: i,
        }));
        const day = dayOf.get(target.id) ?? tradingDay(target.openedAt, timeZone);
        const others: DayTrade[] = byPairDay.get(`${target.accountId}/${setup.id}/${day}`) ?? [];
        breaks = ruleBreaks({
          timeZone,
          setup: limitsOf(setup),
          variant: variant ? limitsOf(variant) : null,
          rules,
          trade: {
            id: target.id,
            accountId: target.accountId,
            setupId: setup.id,
            openedAt: target.openedAt,
            riskAmount: target.riskAmount ?? "0",
            equityAtOpen: equityAt.get(target.accountId)!(target.openedAt),
            ruleChecks: checklist,
          },
          otherTrades: others,
        }).breaks;
      }
      if (breaks.join(",") !== target.ruleBreaks.join(",")) changed.push({ id: target.id, breaks });
    }

    // One statement per thousand changed trades rather than one each.
    for (let i = 0; i < changed.length; i += 1000) {
      const rows = changed.slice(i, i + 1000).map((c) => sql`(${c.id}::uuid, ${`{${c.breaks.join(",")}}`}::journal.rule_break_kind[])`);
      await tx.execute(
        sql`update journal.trades set rule_breaks = changed.breaks from (values ${sql.join(rows, sql`, `)}) as changed(id, breaks) where journal.trades.id = changed.id`,
      );
    }
  }
}

