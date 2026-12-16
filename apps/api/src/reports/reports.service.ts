import { BadRequestException, Inject, Injectable, Logger } from "@nestjs/common";
import { stringify } from "csv-stringify/sync";
import { and, asc, eq, inArray, lte, sql } from "drizzle-orm";
import { Temporal } from "temporal-polyfill";
import { tradingDay } from "../calc/index.js";
import { userTransaction } from "../common/user-lock.js";
import { DATABASE, type Database } from "../db/client.js";
import { qualified } from "../common/sql.js";
import { instruments, reports, setups, setupVariants, tags, trades, tradeTags, tradingAccounts, userSettings } from "../db/schema/index.js";
import { AnalyticsService, breakdownOf, summaryOf, unitsOf } from "../analytics/analytics.service.js";
import { amountsOf, JournalData, type JournalTrade } from "../analytics/journal-data.js";
import type { ReportDetailDto, ReportDto, ReportIncludeDto, ReportSnapshotDto } from "./reports.dto.js";

type ReportRow = typeof reports.$inferSelect;

/** Trades listed in a snapshot: the latest this many; tradesTotal counts them all. */
export const MAX_SNAPSHOT_TRADES = 1000;
/** Points kept of a snapshot's equity curve, evenly spaced, the last one always. */
export const MAX_SNAPSHOT_POINTS = 500;

/** At most `max` items, evenly spaced, the last included: enough to draw the line. */
export function thin<T>(items: readonly T[], max: number): T[] {
  if (items.length <= max) return [...items];
  const step = items.length / max;
  return Array.from({ length: max }, (_, k) => items[Math.min(items.length - 1, Math.floor((k + 1) * step) - 1)]!);
}

const ALL_SECTIONS: Required<ReportIncludeDto> = { breakdowns: true, mistakes: true, days: true, trades: true };
/** Sections left out are included (a validated body carries them as undefined, so they are skipped here). */
export const includeOf = (i: ReportIncludeDto | null | undefined): Required<ReportIncludeDto> => ({
  ...ALL_SECTIONS,
  ...Object.fromEntries(Object.entries(i ?? {}).filter(([, v]) => typeof v === "boolean")),
});

export function reportDto(row: ReportRow): ReportDto {
  const snapshot = row.snapshot as ReportSnapshotDto;
  return {
    id: row.id,
    name: row.name,
    periodStart: row.periodStart,
    periodEnd: row.periodEnd,
    accountIds: row.accountIds,
    auto: row.auto,
    headline: { trades: snapshot.summary.trades, winRate: snapshot.summary.winRate, net: snapshot.summary.net },
    createdAt: row.createdAt.toISOString(),
    version: row.version,
  };
}

export const reportDetailDto = (row: ReportRow): ReportDetailDto => ({
  ...reportDto(row),
  include: includeOf(row.include as ReportIncludeDto),
  snapshot: row.snapshot as ReportSnapshotDto,
});

/** "November 2026": the name of a monthly report. */
export const monthName = (month: Temporal.PlainYearMonth) => `${MONTHS[month.month - 1]} ${month.year}`;
const MONTHS = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"];

/** A spreadsheet reads a cell starting with = + - @ as a formula; text cells get a leading apostrophe (OWASP CSV injection). */
const safeText = (v: string | null) => (v != null && /^[=+\-@\t\r]/.test(v) ? `'${v}` : (v ?? ""));

/** The trades CSV: every column of a trade, numbers exactly as stored. */
const CSV_COLUMNS = [
  "id", "account", "account_currency", "instrument", "setup", "variant", "direction", "status", "opened_at", "closed_at", "trading_day",
  "session", "entry_price", "stop_price", "stop_price_initial", "target_price", "exit_price", "size", "commission", "swap_funding",
  "leverage", "fx_rate_used", "risk_mode", "risk_value", "risk_amount", "planned_r", "realized_r", "gross_pnl", "net_pnl", "broker_pnl",
  "rule_breaks", "tags", "notes", "source", "external_id",
] as const;

/**
 * Reports (PLAN.md §7): a snapshot of a period's numbers, made when the report is created (by the
 * user, or by the monthly job on the 1st for the month before), plus the trades CSV.
 */
@Injectable()
export class ReportsService {
  private readonly logger = new Logger(ReportsService.name);

  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(JournalData) private readonly data: JournalData,
    @Inject(AnalyticsService) private readonly analytics: AnalyticsService,
  ) {}

  /** The report's numbers now: period trading days in the user's zone, these accounts (empty: all). */
  async snapshot(userId: string, period: { start: string; end: string }, accountIds: string[], include: Required<ReportIncludeDto>): Promise<ReportSnapshotDto> {
    const settings = await this.data.userSettings(userId);
    const where = await this.data.where(userId, { accountId: accountIds.length ? accountIds : undefined, from: period.start, to: period.end }, settings.timezone);
    const list = await this.data.trades(where, settings);
    const accounts = await this.db
      .select({ id: tradingAccounts.id, name: tradingAccounts.name, currency: tradingAccounts.accountCurrency })
      .from(tradingAccounts)
      .where(and(eq(tradingAccounts.userId, userId), ...(accountIds.length ? [inArray(tradingAccounts.id, accountIds)] : [])))
      .orderBy(asc(tradingAccounts.name));
    const byDay = new Map<string, JournalTrade[]>();
    for (const t of list) byDay.set(t.day, [...(byDay.get(t.day) ?? []), t]);
    const summary = summaryOf(list, settings, { from: period.start, to: period.end });
    // Bounded, whatever the period: the curve thinned to what a page can draw, the latest trades listed.
    summary.equityCurve = thin(summary.equityCurve, MAX_SNAPSHOT_POINTS);
    return {
      generatedAt: new Date().toISOString(),
      units: unitsOf(settings),
      accounts,
      summary,
      bySession: include.breakdowns ? breakdownOf(list, "session", settings.timezone) : [],
      bySetup: include.breakdowns ? breakdownOf(list, "setup", settings.timezone) : [],
      byInstrument: include.breakdowns ? breakdownOf(list, "instrument", settings.timezone) : [],
      mistakes: include.mistakes ? await this.analytics.mistakes(userId, list, await this.data.tagNames(userId), unitsOf(settings)) : null,
      days: include.days ? [...byDay.entries()].sort(([a], [b]) => a.localeCompare(b)).map(([date, own]) => ({ date, trades: own.length, net: amountsOf(own) })) : [],
      tradesTotal: list.length,
      trades: include.trades
        ? list.slice(-MAX_SNAPSHOT_TRADES).map((t) => ({
            id: t.id,
            day: t.day,
            symbol: t.symbol,
            direction: t.direction,
            accountName: t.accountName,
            setupName: t.setupName,
            variantKey: t.variantKey,
            session: t.session,
            status: t.status,
            result: t.result,
            amounts: t.status === "closed" ? { r: t.realizedR, money: t.money, pips: t.pips } : { r: null, money: null, pips: null },
            ruleBroken: t.ruleBreaks.length > 0,
          }))
        : [],
    };
  }

  async create(userId: string, input: { name: string; periodStart: string; periodEnd: string; accountIds?: string[]; include?: ReportIncludeDto }): Promise<ReportRow> {
    if (input.periodEnd < input.periodStart) throw new BadRequestException({ code: "bad_period", detail: "End is before start" });
    const accountIds = [...new Set(input.accountIds ?? [])];
    if (accountIds.length) {
      const own = await this.db.select({ id: tradingAccounts.id }).from(tradingAccounts).where(and(eq(tradingAccounts.userId, userId), inArray(tradingAccounts.id, accountIds)));
      if (own.length !== accountIds.length) throw new BadRequestException({ code: "unknown_account", detail: "No such account" });
    }
    const include = includeOf(input.include);
    const snapshot = await this.snapshot(userId, { start: input.periodStart, end: input.periodEnd }, accountIds, include);
    return userTransaction(this.db, userId, async (tx) => {
      const [row] = await tx
        .insert(reports)
        .values({ userId, name: input.name, periodStart: input.periodStart, periodEnd: input.periodEnd, accountIds, include, snapshot, auto: false })
        .returning();
      return row!;
    });
  }

  /**
   * The monthly job (PLAN.md §7): for every user with monthly reports on, last month's report, once.
   * "Last month" is on the user's clock, so the report appears on the 1st where they are. A month
   * with no trades gets none; a run that was missed is made up by the next one.
   */
  async createMonthly(now: Temporal.Instant = Temporal.Now.instant()): Promise<number> {
    const users = await this.db.select({ userId: userSettings.userId, timezone: userSettings.timezone }).from(userSettings).where(eq(userSettings.monthlyReports, true));
    let made = 0;
    for (const { userId, timezone } of users) {
      try {
        const month = Temporal.PlainYearMonth.from(now.toZonedDateTimeISO(timezone).toPlainDate()).subtract({ months: 1 });
        const start = month.toPlainDate({ day: 1 }).toString();
        const end = month.toPlainDate({ day: month.daysInMonth }).toString();
        const [existing] = await this.db
          .select({ id: reports.id })
          .from(reports)
          .where(and(eq(reports.userId, userId), eq(reports.periodStart, start), eq(reports.auto, true)));
        if (existing) continue;
        const where = await this.data.where(userId, { from: start, to: end }, timezone);
        const [{ n }] = (await this.db.select({ n: sql<number>`count(*)::int` }).from(trades).where(and(...where))) as [{ n: number }];
        if (n === 0) continue;
        const snapshot = await this.snapshot(userId, { start, end }, [], ALL_SECTIONS);
        const inserted = await userTransaction(this.db, userId, (tx) =>
          tx
            .insert(reports)
            .values({ userId, name: monthName(month), periodStart: start, periodEnd: end, accountIds: [], include: ALL_SECTIONS, snapshot, auto: true })
            .onConflictDoNothing()
            .returning({ id: reports.id }),
        );
        made += inserted.length;
      } catch (error) {
        // One user's failure doesn't stop the others; the next run tries again.
        this.logger.error(`Monthly report for ${userId} failed: ${String(error)}`);
      }
    }
    return made;
  }

  /**
   * Every trade of the report still live, as CSV with a header row and a UTF-8 byte order mark (so a
   * spreadsheet reads it as UTF-8): the trades of its period and accounts that existed when it was made.
   */
  async csv(userId: string, row: ReportRow): Promise<string> {
    const generatedAt = new Date((row.snapshot as ReportSnapshotDto).generatedAt ?? row.createdAt);
    const timeZone = (await this.data.userSettings(userId)).timezone;
    const where = await this.data.where(
      userId,
      { accountId: row.accountIds.length ? row.accountIds : undefined, from: row.periodStart, to: row.periodEnd },
      timeZone,
    );
    const rows = await this.db
      .select({
        t: trades,
        account: tradingAccounts.name,
        currency: tradingAccounts.accountCurrency,
        symbol: instruments.symbol,
        setup: setups.name,
        variantKey: setupVariants.key,
        variantName: setupVariants.name,
        tags: sql<string | null>`(select string_agg(${qualified(tags.name)}, '; ' order by ${qualified(tags.kind)}, ${qualified(tags.position)}, ${qualified(tags.name)}) from ${tradeTags} join ${tags} on ${qualified(tags.id)} = ${qualified(tradeTags.tagId)} where ${qualified(tradeTags.tradeId)} = ${qualified(trades.id)})`,
      })
      .from(trades)
      .innerJoin(tradingAccounts, eq(tradingAccounts.id, trades.accountId))
      .innerJoin(instruments, eq(instruments.id, trades.instrumentId))
      .leftJoin(setups, eq(setups.id, trades.setupId))
      .leftJoin(setupVariants, eq(setupVariants.id, trades.variantId))
      .where(and(...where, lte(trades.createdAt, generatedAt)))
      .orderBy(asc(trades.openedAt), asc(trades.id));
    const records = rows.map(({ t, ...r }) => [
      t.id,
      safeText(r.account),
      r.currency,
      r.symbol,
      safeText(r.setup),
      r.variantKey ? safeText(`${r.variantKey} · ${r.variantName}`) : "",
      t.direction,
      t.status,
      t.openedAt.toISOString(),
      t.closedAt?.toISOString() ?? "",
      tradingDay(t.openedAt, timeZone),
      t.session ?? "",
      t.entryPrice,
      t.stopPrice ?? "",
      t.stopPriceInitial ?? "",
      t.targetPrice ?? "",
      t.exitPrice ?? "",
      t.size,
      t.commission,
      t.swapFunding,
      t.leverage ?? "",
      t.fxRateUsed ?? "",
      t.riskMode ?? "",
      t.riskValue ?? "",
      t.riskAmount ?? "",
      t.plannedR ?? "",
      t.realizedR ?? "",
      t.grossPnl ?? "",
      t.netPnl ?? "",
      t.brokerPnl ?? "",
      t.ruleBreaks.join("; "),
      safeText(r.tags),
      safeText(t.notes),
      t.source,
      safeText(t.externalId),
    ]);
    return `\uFEFF${stringify([[...CSV_COLUMNS], ...records], { record_delimiter: "\r\n" })}`;
  }
}
