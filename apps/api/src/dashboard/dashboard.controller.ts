import { Controller, Get, Inject, Query } from "@nestjs/common";
import { ApiBadRequestResponse, ApiBearerAuth, ApiOkResponse, ApiProperty, ApiPropertyOptional, ApiTags, ApiUnauthorizedResponse } from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { IsArray, IsIn, IsOptional, IsUUID } from "class-validator";
import { and, desc, eq, inArray, isNotNull, isNull, sql } from "drizzle-orm";
import { Temporal } from "temporal-polyfill";
import { DIRECTIONS, SESSIONS } from "../calc/index.js";
import { ProblemDto } from "../common/problem.dto.js";
import { IsPlainDate, ToArray } from "../common/validation.js";
import { DATABASE, type Database } from "../db/client.js";
import { dailyReviews, dataSource, importJobs, syncRuns, trades, tradingAccounts } from "../db/schema/index.js";
import { BreakdownGroupDto, EquityPointDto, NullableAmountsDto, PeriodDto, SummaryDto } from "../analytics/analytics.dto.js";
import { breakdownOf, equityCurve, inClosingOrder, summaryOf } from "../analytics/analytics.service.js";
import { AmountsDto, JournalData, type JournalTrade } from "../analytics/journal-data.js";

export const DASHBOARD_PERIODS = ["week", "month"] as const;

export class DashboardQuery {
  @ApiPropertyOptional({ type: [String], format: "uuid", description: "The account(s) shown; all when left out" })
  @IsOptional()
  @ToArray()
  @IsArray()
  @IsUUID("all", { each: true })
  accountId?: string[];
  @ApiPropertyOptional({ enum: DASHBOARD_PERIODS, default: "week", description: "The week (Monday to Sunday) or month containing `date`" })
  @IsOptional()
  @IsIn(DASHBOARD_PERIODS)
  period?: (typeof DASHBOARD_PERIODS)[number];
  @ApiPropertyOptional({ format: "date", description: "A day in the period; default today (user's time zone)" }) @IsOptional() @IsPlainDate() date?: string;
}

export class DashboardPeriodDto extends PeriodDto {
  @ApiProperty({ enum: DASHBOARD_PERIODS }) kind!: (typeof DASHBOARD_PERIODS)[number];
  @ApiProperty({ example: 50, description: "ISO week number of the period's first day" }) isoWeek!: number;
}

export class RecentTradeDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ example: "EURUSD" }) symbol!: string;
  @ApiProperty({ enum: DIRECTIONS }) direction!: (typeof DIRECTIONS)[number];
  @ApiProperty({ enum: SESSIONS, nullable: true }) session!: (typeof SESSIONS)[number] | null;
  @ApiProperty({ type: String, nullable: true }) setupName!: string | null;
  @ApiProperty({ type: String, nullable: true }) variantKey!: string | null;
  @ApiProperty({ enum: ["open", "closed"] }) status!: "open" | "closed";
  @ApiProperty({ enum: ["win", "loss", "breakeven"], nullable: true }) result!: "win" | "loss" | "breakeven" | null;
  @ApiProperty({ type: NullableAmountsDto, description: "null while open" }) amounts!: NullableAmountsDto;
  @ApiProperty({ format: "date-time" }) openedAt!: string;
  @ApiProperty({ format: "date" }) day!: string;
  @ApiProperty({ description: "Breaks at least one rule" }) ruleBroken!: boolean;
}

export class ReviewDueDto {
  @ApiProperty({ description: "Closed trades in the period missing notes or a screenshot" }) tradesNeedingNotes!: number;
  @ApiProperty({ description: "Trading days in the period with trades and no review marked done" }) daysUnreviewed!: number;
  @ApiProperty({ type: [String], format: "date", description: "Those days, oldest first" }) unreviewedDays!: string[];
}

export class EquityDto {
  @ApiProperty({ format: "date", description: "The 1st of the month the period starts in" }) from!: string;
  @ApiProperty({ format: "date", description: "The period's last day" }) to!: string;
  @ApiProperty({ type: [EquityPointDto] }) points!: EquityPointDto[];
  @ApiProperty({ type: AmountsDto }) net!: AmountsDto;
  @ApiProperty({ type: AmountsDto, description: "What following every rule would have made" }) ifRulesFollowed!: AmountsDto;
}

export class LastSyncDto {
  @ApiProperty({ format: "date-time" }) at!: string;
  @ApiProperty() accountName!: string;
  @ApiProperty({ enum: dataSource.enumValues }) source!: (typeof dataSource.enumValues)[number];
}

export class DashboardDto {
  @ApiProperty({ type: DashboardPeriodDto }) period!: DashboardPeriodDto;
  @ApiProperty({ type: SummaryDto, description: "The period's results; its equityCurve covers the period only" }) summary!: SummaryDto;
  @ApiProperty({ type: EquityDto, description: "From the 1st of the period's first month to the period's end, for the dashboard's curve" }) equity!: EquityDto;
  @ApiProperty({ type: [RecentTradeDto], description: "The latest five trades opened, any period" }) recentTrades!: RecentTradeDto[];
  @ApiProperty({ type: ReviewDueDto }) review!: ReviewDueDto;
  @ApiProperty({ type: [BreakdownGroupDto], description: "The period's results per setup, best average R first" }) setups!: BreakdownGroupDto[];
  @ApiProperty({ description: "Live trades in these accounts, all time" }) totalTrades!: number;
  @ApiProperty({ type: LastSyncDto, nullable: true, description: "The latest finished import or broker sync" }) lastSync!: LastSyncDto | null;
}

const recentDto = (t: JournalTrade): RecentTradeDto => ({
  id: t.id,
  symbol: t.symbol,
  direction: t.direction,
  session: t.session,
  setupName: t.setupName,
  variantKey: t.variantKey,
  status: t.status,
  result: t.result,
  amounts: t.status === "closed" ? { r: t.realizedR, money: t.money, pips: t.pips } : { r: null, money: null, pips: null },
  openedAt: t.openedAt.toISOString(),
  day: t.day,
  ruleBroken: t.ruleBreaks.length > 0,
});

/** The Home screen (Mobile — Dashboard) in one call (PLAN.md §7). */
@ApiTags("dashboard")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("dashboard")
export class DashboardController {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(JournalData) private readonly data: JournalData,
  ) {}

  /** A period's results, the month's equity curve, the latest trades, what still needs a review, and the last sync. */
  @Get()
  @ApiOkResponse({ type: DashboardDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  async get(@Session() session: UserSession, @Query() q: DashboardQuery): Promise<DashboardDto> {
    const userId = session.user.id;
    const settings = await this.data.userSettings(userId);
    const tz = settings.timezone;
    const day = q.date ? Temporal.PlainDate.from(q.date) : Temporal.Now.plainDateISO(tz);
    const kind = q.period ?? "week";
    const from = kind === "week" ? day.subtract({ days: day.dayOfWeek - 1 }) : day.with({ day: 1 });
    const to = kind === "week" ? from.add({ days: 6 }) : day.with({ day: day.daysInMonth });
    // The 1st of the month the period starts in: a week across two months draws from the earlier 1st.
    const monthStart = from.with({ day: 1 });
    const filter = { accountId: q.accountId };

    const [periodTrades, monthTrades, latest] = [
      await this.data.trades(await this.data.where(userId, { ...filter, from: from.toString(), to: to.toString() }, tz), settings),
      await this.data.trades(await this.data.where(userId, { ...filter, from: monthStart.toString(), to: to.toString() }, tz), settings),
      await this.latestIds(userId, q.accountId),
    ];
    const recent = latest.length ? await this.data.trades(await this.data.where(userId, filter, tz).then((w) => [...w, inArray(trades.id, latest)]), settings) : [];

    const monthClosed = inClosingOrder(monthTrades);
    const points = equityCurve(monthClosed);
    const last = points[points.length - 1];
    const zero = { r: "0.00", money: "0.00", pips: "0.0", unconvertedTrades: 0 };

    const tradeDays = [...new Set(periodTrades.map((t) => t.day))].sort();
    const reviewed = tradeDays.length
      ? new Set(
          (
            await this.db
              .select({ date: dailyReviews.date })
              .from(dailyReviews)
              .where(and(eq(dailyReviews.userId, userId), inArray(dailyReviews.date, tradeDays), isNotNull(dailyReviews.reviewedAt)))
          ).map((r) => r.date),
        )
      : new Set<string>();
    const unreviewedDays = tradeDays.filter((d) => !reviewed.has(d));

    const accountScope = q.accountId?.length ? [inArray(trades.accountId, q.accountId)] : [];
    const [{ total }] = (await this.db
      .select({ total: sql<number>`count(*)::int` })
      .from(trades)
      .where(and(eq(trades.userId, userId), isNull(trades.deletedAt), ...accountScope))) as [{ total: number }];
    const [sync] = await this.db
      .select({
        at: syncRuns.finishedAt,
        accountName: tradingAccounts.name,
        // An import's own source (its preset; a custom mapping is "csv"), else the account's connection.
        source: sql<(typeof dataSource.enumValues)[number]>`case when ${importJobs.id} is null then ${tradingAccounts.source}::text when ${importJobs.preset} = 'custom' then 'csv' else ${importJobs.preset} end`,
      })
      .from(syncRuns)
      .innerJoin(tradingAccounts, eq(tradingAccounts.id, syncRuns.accountId))
      .leftJoin(importJobs, eq(importJobs.syncRunId, syncRuns.id))
      .where(and(eq(syncRuns.userId, userId), eq(syncRuns.status, "succeeded"), isNotNull(syncRuns.finishedAt), ...(q.accountId?.length ? [inArray(syncRuns.accountId, q.accountId)] : [])))
      .orderBy(desc(syncRuns.finishedAt))
      .limit(1);

    const setups = breakdownOf(periodTrades, "setup", tz).sort(
      (a, b) => (b.avgR == null ? -Infinity : Number(b.avgR)) - (a.avgR == null ? -Infinity : Number(a.avgR)) || a.key.localeCompare(b.key),
    );

    return {
      period: { kind, from: from.toString(), to: to.toString(), isoWeek: from.weekOfYear ?? 0 },
      summary: summaryOf(periodTrades, settings, { from: from.toString(), to: to.toString() }),
      equity: {
        from: monthStart.toString(),
        to: to.toString(),
        points,
        net: last?.total ?? zero,
        ifRulesFollowed: last?.rulesFollowed ?? zero,
      },
      recentTrades: latest.map((id) => recent.find((t) => t.id === id)).filter((t): t is JournalTrade => t != null).map(recentDto),
      review: {
        tradesNeedingNotes: periodTrades.filter((t) => t.status === "closed" && (!t.notes?.trim() || !t.hasScreenshot)).length,
        daysUnreviewed: unreviewedDays.length,
        unreviewedDays,
      },
      setups,
      totalTrades: total,
      lastSync: sync?.at ? { at: sync.at.toISOString(), accountName: sync.accountName, source: sync.source } : null,
    };
  }

  /** The five trades opened last. */
  private async latestIds(userId: string, accountIds?: string[]): Promise<string[]> {
    const rows = await this.db
      .select({ id: trades.id })
      .from(trades)
      .where(and(eq(trades.userId, userId), isNull(trades.deletedAt), ...(accountIds?.length ? [inArray(trades.accountId, accountIds)] : [])))
      .orderBy(desc(trades.openedAt), desc(trades.id))
      .limit(5);
    return rows.map((r) => r.id);
  }
}
