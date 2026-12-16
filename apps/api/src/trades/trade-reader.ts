import { Inject, Injectable } from "@nestjs/common";
import { inOrder } from "../common/in-order.js";
import { and, asc, eq, inArray, type SQL, sql } from "drizzle-orm";
import { pipsBetween, resultPips, tradingDay } from "../calc/index.js";
import { trimDecimal } from "../common/decimal-text.js";
import { DATABASE, type Database } from "../db/client.js";
import {
  instruments,
  setups,
  setupVariants,
  tags,
  tradeEvents,
  tradeExits,
  tradeRuleChecks,
  trades,
  tradeScreenshots,
  tradeTags,
  tradingAccounts,
} from "../db/schema/index.js";
import { ObjectStorage } from "../storage/object-storage.js";
import { resultValue } from "./trade-filter.js";
import type { ScreenshotDto, TradeDto, TradeSummaryDto } from "./trade.dto.js";
import type { Tx } from "../db/client.js";

const dec = (v: string | null) => (v == null ? null : trimDecimal(v));
const iso = (v: Date | null) => (v == null ? null : v.toISOString());

export type ScreenshotRow = typeof tradeScreenshots.$inferSelect;

/** Builds the trade responses: everything Trade detail shows, in one shape for lists and detail. */
@Injectable()
export class TradeReader {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(ObjectStorage) private readonly storage: ObjectStorage,
  ) {}

  async screenshotDto(s: ScreenshotRow): Promise<ScreenshotDto> {
    return {
      id: s.id,
      tradeId: s.tradeId,
      status: s.status,
      url: s.status === "ready" ? await this.storage.readUrl(s.objectKey) : null,
      contentType: s.contentType,
      bytes: s.bytes,
      width: s.width,
      height: s.height,
      timeframeLabel: s.timeframeLabel,
      position: s.position,
      version: s.version,
    };
  }

  /** The trades with these ids (deleted ones included), in the order given; missing ids are skipped. */
  async load(userId: string, ids: string[], timeZone: string, tx: Tx = this.db): Promise<TradeDto[]> {
    if (ids.length === 0) return [];
    const rows = await tx
      .select({
        trade: trades,
        accountName: tradingAccounts.name,
        accountCurrency: tradingAccounts.accountCurrency,
        symbol: instruments.symbol,
        setupName: setups.name,
        variantKey: setupVariants.key,
        variantName: setupVariants.name,
      })
      .from(trades)
      .innerJoin(tradingAccounts, eq(tradingAccounts.id, trades.accountId))
      .innerJoin(instruments, eq(instruments.id, trades.instrumentId))
      .leftJoin(setups, eq(setups.id, trades.setupId))
      .leftJoin(setupVariants, eq(setupVariants.id, trades.variantId))
      .where(and(eq(trades.userId, userId), inArray(trades.id, ids)));

    const [exits, checks, tagRows, shots, events] = await inOrder([
      tx.select().from(tradeExits).where(inArray(tradeExits.tradeId, ids)).orderBy(asc(tradeExits.at), asc(tradeExits.id)),
      tx.select().from(tradeRuleChecks).where(inArray(tradeRuleChecks.tradeId, ids)).orderBy(asc(tradeRuleChecks.id)),
      tx
        .select({ tradeId: tradeTags.tradeId, id: tags.id, kind: tags.kind, name: tags.name })
        .from(tradeTags)
        .innerJoin(tags, eq(tags.id, tradeTags.tagId))
        .where(inArray(tradeTags.tradeId, ids))
        .orderBy(asc(tags.kind), asc(tags.position), asc(tags.id)),
      tx.select().from(tradeScreenshots).where(inArray(tradeScreenshots.tradeId, ids)).orderBy(asc(tradeScreenshots.position), asc(tradeScreenshots.id)),
      tx.select().from(tradeEvents).where(inArray(tradeEvents.tradeId, ids)).orderBy(asc(tradeEvents.at), asc(tradeEvents.id)),
    ]);
    const group = <T extends { tradeId: string }>(list: T[]) => {
      const map = new Map<string, T[]>();
      for (const item of list) map.set(item.tradeId, [...(map.get(item.tradeId) ?? []), item]);
      return map;
    };
    const exitsBy = group(exits);
    const checksBy = group(checks);
    const tagsBy = group(tagRows);
    const shotsBy = group(shots);
    const eventsBy = group(events);
    const shotDtos = new Map(await Promise.all(shots.map(async (s) => [s.id, await this.screenshotDto(s)] as const)));

    const byId = new Map(
      rows.map(({ trade: t, ...r }) => {
        const resultOf = t.realizedR ?? t.netPnl;
        const sign = resultOf == null ? null : Math.sign(Number(resultOf));
        const dto: TradeDto = {
          id: t.id,
          version: t.version,
          accountId: t.accountId,
          accountName: r.accountName,
          accountCurrency: r.accountCurrency,
          instrumentId: t.instrumentId,
          symbol: r.symbol,
          setupId: t.setupId,
          setupName: r.setupName,
          variantId: t.variantId,
          variantKey: r.variantKey,
          variantName: r.variantName,
          direction: t.direction,
          status: t.status,
          entryPrice: trimDecimal(t.entryPrice),
          stopPrice: dec(t.stopPrice),
          stopPriceInitial: dec(t.stopPriceInitial),
          targetPrice: dec(t.targetPrice),
          exitPrice: dec(t.exitPrice),
          size: trimDecimal(t.size),
          openedAt: t.openedAt.toISOString(),
          closedAt: iso(t.closedAt),
          tradingDay: tradingDay(t.openedAt, timeZone),
          session: t.session,
          commission: trimDecimal(t.commission),
          swapFunding: trimDecimal(t.swapFunding),
          leverage: dec(t.leverage),
          source: t.source,
          externalId: t.externalId,
          brokerPnl: t.brokerPnl,
          fxRateUsed: dec(t.fxRateUsed),
          riskMode: t.riskMode,
          riskValue: dec(t.riskValue),
          riskAmount: t.riskAmount,
          plannedR: t.plannedR,
          realizedR: t.realizedR,
          stopPips: t.stopPrice == null ? null : pipsBetween(t.entryPrice, t.stopPrice, t.pipSize).toFixed(1),
          targetPips: t.targetPrice == null ? null : pipsBetween(t.entryPrice, t.targetPrice, t.pipSize).toFixed(1),
          resultPips:
            t.exitPrice == null ? null : resultPips({ direction: t.direction, entry: t.entryPrice, exit: t.exitPrice, pipSize: t.pipSize }).toFixed(1),
          grossPnl: t.grossPnl,
          netPnl: t.netPnl,
          result: t.status !== "closed" || sign == null ? null : sign > 0 ? "win" : sign < 0 ? "loss" : "breakeven",
          ruleBreaks: t.ruleBreaks,
          ruleChecks: (checksBy.get(t.id) ?? []).map((c) => ({
            id: c.id,
            setupRuleId: c.setupRuleId,
            variantRuleChangeId: c.variantRuleChangeId,
            kind: c.ruleKind,
            text: c.ruleText,
            followed: c.followed,
          })),
          exits: (exitsBy.get(t.id) ?? []).map((e) => ({ id: e.id, price: trimDecimal(e.price), size: trimDecimal(e.size), at: e.at.toISOString() })),
          tags: (tagsBy.get(t.id) ?? []).map(({ id, kind, name }) => ({ id, kind, name })),
          screenshots: (shotsBy.get(t.id) ?? []).map((s) => shotDtos.get(s.id)!),
          events: (eventsBy.get(t.id) ?? []).map((e) => ({ id: e.id, at: e.at.toISOString(), kind: e.kind, data: e.data as Record<string, unknown> })),
          notes: t.notes,
          clientUpdatedAt: iso(t.clientUpdatedAt),
          createdAt: t.createdAt.toISOString(),
          updatedAt: t.updatedAt.toISOString(),
          deletedAt: iso(t.deletedAt),
        };
        return [t.id, dto];
      }),
    );
    return ids.flatMap((id) => (byId.has(id) ? [byId.get(id)!] : []));
  }

  async loadOne(userId: string, id: string, timeZone: string, tx: Tx = this.db): Promise<TradeDto | null> {
    return (await this.load(userId, [id], timeZone, tx))[0] ?? null;
  }

  /** Counts and R over every trade matching `where`. */
  async summary(where: SQL[]): Promise<TradeSummaryDto> {
    const [row] = await this.db
      .select({
        trades: sql<number>`count(*)::int`,
        closed: sql<number>`count(*) filter (where ${trades.status} = 'closed')::int`,
        wins: sql<number>`count(*) filter (where ${trades.status} = 'closed' and ${resultValue()} > 0)::int`,
        losses: sql<number>`count(*) filter (where ${trades.status} = 'closed' and ${resultValue()} < 0)::int`,
        breakeven: sql<number>`count(*) filter (where ${trades.status} = 'closed' and ${resultValue()} = 0)::int`,
        avgR: sql<string | null>`round(avg(${trades.realizedR}) filter (where ${trades.status} = 'closed'), 2)::text`,
        netR: sql<string>`coalesce(sum(${trades.realizedR}) filter (where ${trades.status} = 'closed'), 0)::text`,
        ruleBroken: sql<number>`count(*) filter (where cardinality(${trades.ruleBreaks}) > 0)::int`,
        winRate: sql<string | null>`round(100.0 * count(*) filter (where ${trades.status} = 'closed' and ${resultValue()} > 0) / nullif(count(*) filter (where ${trades.status} = 'closed'), 0), 1)::text`,
      })
      .from(trades)
      .where(and(...where));
    return row!;
  }
}
