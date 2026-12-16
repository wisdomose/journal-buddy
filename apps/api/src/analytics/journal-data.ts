import { Inject, Injectable, Logger, NotFoundException } from "@nestjs/common";
import { ApiProperty, ApiPropertyOptional } from "@nestjs/swagger";
import { IsArray, IsIn, IsOptional, IsUUID } from "class-validator";
import { and, asc, between, eq, inArray, type SQL, sql } from "drizzle-orm";
import type { Decimal } from "decimal.js";
import { Temporal } from "temporal-polyfill";
import {
  chooseRate,
  dec,
  type FxRow,
  rateDate,
  resultOf,
  resultPips,
  roundMoney,
  SESSIONS,
  type Session,
  type TradeOutcome,
  tradingDay,
} from "../calc/index.js";
import { IsPlainDate, ToArray } from "../common/validation.js";
import { DATABASE, type Database } from "../db/client.js";
import { qualified } from "../common/sql.js";
import {
  displayUnit,
  folders,
  fxRates,
  instruments,
  setups,
  setupVariants,
  tags,
  trades,
  tradeScreenshots,
  tradeTags,
  tradingAccounts,
} from "../db/schema/index.js";
import { FxRatesService } from "../fx/fx-rates.service.js";
import { SettingsService, type UserSettingsRow } from "../settings/settings.service.js";
import { type TradeFilterDto, tradeFilterSql } from "../trades/trade-filter.js";

/**
 * The filters every analytics-type endpoint takes (PLAN.md §7): accounts, trading days (the user's
 * time zone, by the day a trade was opened, as GET /trades), setup, variant, instrument, session
 * and a folder's saved filter. Lists: repeat the parameter or comma-separate.
 */
export class AnalyticsFilterQuery {
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @IsUUID("all", { each: true }) accountId?: string[];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @IsUUID("all", { each: true }) setupId?: string[];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @IsUUID("all", { each: true }) variantId?: string[];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @IsUUID("all", { each: true }) instrumentId?: string[];
  @ApiPropertyOptional({ enum: SESSIONS, isArray: true }) @IsOptional() @ToArray() @IsArray() @IsIn(SESSIONS, { each: true }) session?: Session[];
  @ApiPropertyOptional({ format: "date", description: "First trading day (user's time zone), inclusive" }) @IsOptional() @IsPlainDate() from?: string;
  @ApiPropertyOptional({ format: "date", description: "Last trading day (user's time zone), inclusive" }) @IsOptional() @IsPlainDate() to?: string;
  @ApiPropertyOptional({ format: "uuid", description: "Also apply this folder's saved filter" }) @IsOptional() @IsUUID() folderId?: string;
}

/** One result in all three units; the app shows the one the user picked (settings.displayUnit). */
export class AmountsDto {
  @ApiProperty({ example: "3.40", description: "R multiples (trades with a stop)" }) r!: string;
  @ApiProperty({ example: "1286.00", description: "Money in the base currency, over the trades a rate converts (see unconvertedTrades)" }) money!: string;
  @ApiProperty({ example: "42.5", description: "Pips (points for indices and crypto)" }) pips!: string;
  @ApiProperty({ example: 0, description: "Closed trades left out of money: no exchange rate converts them" }) unconvertedTrades!: number;
}

/** What every analytics response says about its units. */
export class UnitsDto {
  @ApiProperty({ enum: displayUnit.enumValues, description: "The unit the user chose to see results in" }) displayUnit!: (typeof displayUnit.enumValues)[number];
  @ApiProperty({ example: "USD", description: "The currency of every money amount (the user's base currency)" }) currency!: string;
}

/** A trade as analytics reads it: identity, names, and its result in R, base-currency money and pips. */
export interface JournalTrade {
  id: string;
  accountId: string;
  accountName: string;
  instrumentId: string;
  symbol: string;
  setupId: string | null;
  setupName: string | null;
  variantId: string | null;
  variantKey: string | null;
  variantName: string | null;
  direction: "long" | "short";
  status: "open" | "closed";
  session: Session | null;
  openedAt: Date;
  closedAt: Date | null;
  /** Trading day opened, user's zone. */
  day: string;
  realizedR: string | null;
  /** Net P&L in the account currency, as stored. */
  netPnl: string | null;
  /** Net P&L in the base currency; null while open or when no rate converts it. */
  money: string | null;
  pips: string | null;
  result: TradeOutcome | null;
  ruleBreaks: string[];
  notes: string | null;
  hasScreenshot: boolean;
  tagIds: string[];
}

/** USDT is priced as USD (PLAN.md §5). */
const sameCurrency = (a: string, b: string) => (a === "USDT" ? "USD" : a) === (b === "USDT" ? "USD" : b);

/**
 * Reads trades for analytics, Compare, the dashboard, the calendar and reports: one query, with each
 * closed trade's money converted into the user's base currency at the rate of its closing date (UTC),
 * chosen like a trade's own rate (calc chooseRate over the stored rows).
 */
@Injectable()
export class JournalData {
  private readonly logger = new Logger(JournalData.name);

  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(SettingsService) private readonly settings: SettingsService,
    @Inject(FxRatesService) private readonly fx: FxRatesService,
  ) {}

  userSettings(userId: string): Promise<UserSettingsRow> {
    return this.settings.get(userId);
  }

  /** The SQL for a filter query; a folderId the user doesn't have is a 404. */
  async where(userId: string, q: AnalyticsFilterQuery, timeZone: string): Promise<SQL[]> {
    const where = tradeFilterSql(
      userId,
      { accountIds: q.accountId, setupIds: q.setupId, variantIds: q.variantId, instrumentIds: q.instrumentId, sessions: q.session, from: q.from, to: q.to },
      timeZone,
    );
    if (q.folderId) {
      const [folder] = await this.db.select().from(folders).where(and(eq(folders.id, q.folderId), eq(folders.userId, userId)));
      if (!folder) throw new NotFoundException({ code: "folder_not_found", detail: "No such folder" });
      where.push(...tradeFilterSql(userId, folder.filter as TradeFilterDto, timeZone));
    }
    return where;
  }

  /** Live trades matching `where`, oldest opened first (closed ones carry their results). */
  async trades(where: SQL[], settings: UserSettingsRow): Promise<JournalTrade[]> {
    const rows = await this.db
      .select({
        t: {
          id: trades.id,
          accountId: trades.accountId,
          instrumentId: trades.instrumentId,
          setupId: trades.setupId,
          variantId: trades.variantId,
          direction: trades.direction,
          status: trades.status,
          session: trades.session,
          openedAt: trades.openedAt,
          closedAt: trades.closedAt,
          entryPrice: trades.entryPrice,
          exitPrice: trades.exitPrice,
          pipSize: trades.pipSize,
          realizedR: trades.realizedR,
          netPnl: trades.netPnl,
          ruleBreaks: trades.ruleBreaks,
          notes: trades.notes,
        },
        accountName: tradingAccounts.name,
        accountCurrency: tradingAccounts.accountCurrency,
        symbol: instruments.symbol,
        setupName: setups.name,
        variantKey: setupVariants.key,
        variantName: setupVariants.name,
        hasScreenshot: sql<boolean>`exists (select 1 from ${tradeScreenshots} where ${qualified(tradeScreenshots.tradeId)} = ${qualified(trades.id)} and ${qualified(tradeScreenshots.status)} = 'ready')`,
      })
      .from(trades)
      .innerJoin(tradingAccounts, eq(tradingAccounts.id, trades.accountId))
      .innerJoin(instruments, eq(instruments.id, trades.instrumentId))
      .leftJoin(setups, eq(setups.id, trades.setupId))
      .leftJoin(setupVariants, eq(setupVariants.id, trades.variantId))
      .where(and(...where))
      .orderBy(asc(trades.openedAt), asc(trades.id));
    if (rows.length === 0) return [];

    const ids = rows.map((r) => r.t.id);
    const tagRows: { tradeId: string; tagId: string }[] = [];
    for (let i = 0; i < ids.length; i += 5000) {
      tagRows.push(
        ...(await this.db
          .select({ tradeId: tradeTags.tradeId, tagId: tradeTags.tagId })
          .from(tradeTags)
          .where(inArray(tradeTags.tradeId, ids.slice(i, i + 5000)))),
      );
    }
    const tagsBy = new Map<string, string[]>();
    for (const r of tagRows) tagsBy.set(r.tradeId, [...(tagsBy.get(r.tradeId) ?? []), r.tagId]);

    const rate = await this.converter(
      settings.baseCurrency,
      rows.flatMap((r) => (r.t.status === "closed" && r.t.netPnl != null && r.t.closedAt ? [{ currency: r.accountCurrency, on: rateDate(r.t.closedAt) }] : [])),
    );

    return rows.map(({ t, ...r }) => {
      const pips = t.exitPrice == null || t.status !== "closed" ? null : resultPips({ direction: t.direction, entry: t.entryPrice, exit: t.exitPrice, pipSize: t.pipSize }).toFixed(1);
      const money =
        t.status !== "closed" || t.netPnl == null || t.closedAt == null
          ? null
          : (() => {
              const k = rate(r.accountCurrency, rateDate(t.closedAt));
              return k == null ? null : roundMoney(dec(t.netPnl).times(k)).toFixed(2);
            })();
      return {
        id: t.id,
        accountId: t.accountId,
        accountName: r.accountName,
        instrumentId: t.instrumentId,
        symbol: r.symbol,
        setupId: t.setupId,
        setupName: r.setupName,
        variantId: t.variantId,
        variantKey: r.variantKey,
        variantName: r.variantName,
        direction: t.direction,
        status: t.status,
        session: t.session,
        openedAt: t.openedAt,
        closedAt: t.closedAt,
        day: tradingDay(t.openedAt, settings.timezone),
        realizedR: t.realizedR,
        netPnl: t.netPnl,
        money,
        pips,
        result: t.status === "closed" ? resultOf({ realizedR: t.realizedR, netPnl: t.netPnl, pips }) : null,
        ruleBreaks: t.ruleBreaks,
        notes: t.notes,
        hasScreenshot: r.hasScreenshot,
        tagIds: tagsBy.get(t.id) ?? [],
      };
    });
  }

  /** The user's tags by id (names for mistakes, search). */
  async tagNames(userId: string): Promise<Map<string, { kind: "mood" | "mistake"; name: string }>> {
    const rows = await this.db.select({ id: tags.id, kind: tags.kind, name: tags.name }).from(tags).where(eq(tags.userId, userId));
    return new Map(rows.map((r) => [r.id, { kind: r.kind, name: r.name }]));
  }

  /**
   * A lookup of the rate turning one unit of an account currency into `base` on a date, over the
   * stored rows covering every date asked for. Dates no stored row reaches are fetched once from
   * Frankfurter (ensureRates); if that fails, those amounts stay unknown (null).
   */
  private async converter(base: string, needs: { currency: string; on: string }[]): Promise<(currency: string, on: string) => Decimal | null> {
    const foreign = needs.filter((n) => !sameCurrency(n.currency, base));
    if (foreign.length === 0) return (currency) => (sameCurrency(currency, base) ? dec("1") : null);
    const dates = foreign.map((n) => n.on).sort();
    const first = Temporal.PlainDate.from(dates[0]!);
    const last = dates[dates.length - 1]!;
    const load = () =>
      this.db
        .select({ date: fxRates.date, base: fxRates.base, quote: fxRates.quote, rate: fxRates.rate })
        .from(fxRates)
        .where(between(fxRates.date, first.subtract({ days: 31 }).toString(), last));
    let rows: FxRow[] = await load();
    const resolves = (n: { currency: string; on: string }) => chooseRate(rows, n.currency, base, n.on) != null;
    const missing = foreign.filter((n) => !resolves(n));
    if (missing.length) {
      try {
        await this.fx.ensureRates([...new Set([...missing.map((n) => n.currency), base])], missing.map((n) => n.on).sort()[0]!);
        rows = await load();
      } catch (error) {
        this.logger.warn(`Rates for analytics not fetched: ${String(error)}`);
      }
    }
    const memo = new Map<string, Decimal | null>();
    return (currency, on) => {
      if (sameCurrency(currency, base)) return dec("1");
      const key = `${currency}/${on}`;
      if (!memo.has(key)) memo.set(key, chooseRate(rows, currency, base, on)?.rate ?? null);
      return memo.get(key)!;
    };
  }
}

/** Results of closed trades as calc reads them: classified by the account currency's net, summed in the base currency. */
export const closedResults = (list: readonly JournalTrade[]) =>
  list.filter((t) => t.status === "closed").map((t) => ({ realizedR: t.realizedR, netPnl: t.netPnl, money: t.money, pips: t.pips }));

/** Running Σ of the three units; a trade no rate converts is left out of the money and counted. */
export class AmountsTotal {
  private r = dec("0");
  private money = dec("0");
  private pips = dec("0");
  private unconverted = 0;

  add(t: JournalTrade): this {
    if (t.status !== "closed") return this;
    if (t.realizedR != null) this.r = this.r.plus(t.realizedR);
    if (t.money == null) this.unconverted++;
    else this.money = this.money.plus(t.money);
    if (t.pips != null) this.pips = this.pips.plus(t.pips);
    return this;
  }

  dto(): AmountsDto {
    return { r: this.r.toFixed(2), money: this.money.toFixed(2), pips: this.pips.toFixed(1), unconvertedTrades: this.unconverted };
  }
}

/** Σ of the three units over closed trades. */
export function amountsOf(list: readonly JournalTrade[]): AmountsDto {
  const total = new AmountsTotal();
  for (const t of list) total.add(t);
  return total.dto();
}
