import { BadRequestException, Controller, Get, Inject, Query } from "@nestjs/common";
import { ApiBadRequestResponse, ApiBearerAuth, ApiNotFoundResponse, ApiOkResponse, ApiProperty, ApiTags, ApiUnauthorizedResponse } from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { Matches } from "class-validator";
import { and, between, eq } from "drizzle-orm";
import { Temporal } from "temporal-polyfill";
import { percent, resultOf } from "../calc/index.js";
import { ProblemDto } from "../common/problem.dto.js";
import { DATABASE, type Database } from "../db/client.js";
import { dailyReviews } from "../db/schema/index.js";
import { AmountsDto, amountsOf, AnalyticsFilterQuery, JournalData, type JournalTrade, UnitsDto } from "../analytics/journal-data.js";
import { unitsOf } from "../analytics/analytics.service.js";

export class CalendarQuery extends AnalyticsFilterQuery {
  @ApiProperty({ example: "2026-12", description: "The month, YYYY-MM" }) @Matches(/^\d{4}-(0[1-9]|1[0-2])$/, { message: "month must be YYYY-MM" }) month!: string;
}

export class CalendarDayDto {
  @ApiProperty({ format: "date" }) date!: string;
  @ApiProperty({ description: "false for the days of the weeks around the month" }) inMonth!: boolean;
  @ApiProperty({ description: "Trades opened that trading day" }) trades!: number;
  @ApiProperty() closed!: number;
  @ApiProperty() wins!: number;
  @ApiProperty() losses!: number;
  @ApiProperty({ type: AmountsDto, description: "Net of the day's closed trades" }) net!: AmountsDto;
  @ApiProperty({ enum: ["win", "loss", "breakeven"], nullable: true, description: "By the day's net R when every closed trade has R; when one has none (an import without a stop), by the day's net money as shown; null when that money leaves a trade out (no rate) or nothing closed" })
  result!: "win" | "loss" | "breakeven" | null;
  @ApiProperty({ description: "Trades breaking a rule" }) ruleBroken!: number;
  @ApiProperty({ description: "A daily review is written" }) reviewWritten!: boolean;
  @ApiProperty({ description: "The review is marked done" }) reviewed!: boolean;
}

export class CalendarWeekDto {
  @ApiProperty({ example: 50 }) isoWeek!: number;
  @ApiProperty({ format: "date", description: "Monday" }) from!: string;
  @ApiProperty({ format: "date", description: "Sunday" }) to!: string;
  @ApiProperty({ description: "All seven days, those outside the month included" }) trades!: number;
  @ApiProperty() closed!: number;
  @ApiProperty({ type: AmountsDto }) net!: AmountsDto;
}

export class CalendarTotalsDto {
  @ApiProperty() trades!: number;
  @ApiProperty() closed!: number;
  @ApiProperty({ type: AmountsDto }) net!: AmountsDto;
  @ApiProperty({ type: String, nullable: true, description: "Wins ÷ closed × 100, 1 decimal" }) winRate!: string | null;
  @ApiProperty({ description: "Days with trades" }) tradingDays!: number;
  @ApiProperty() greenDays!: number;
  @ApiProperty() redDays!: number;
  @ApiProperty({ description: "Trading days whose review is marked done" }) reviewedDays!: number;
  @ApiProperty() ruleBroken!: number;
}

export class CalendarDto {
  @ApiProperty({ example: "2026-12" }) month!: string;
  @ApiProperty({ format: "date", description: "Today on the user's clock" }) today!: string;
  @ApiProperty({ type: UnitsDto }) units!: UnitsDto;
  @ApiProperty({ type: [CalendarDayDto], description: "Monday of the first week to Sunday of the last, in order" }) days!: CalendarDayDto[];
  @ApiProperty({ type: [CalendarWeekDto] }) weeks!: CalendarWeekDto[];
  @ApiProperty({ type: CalendarTotalsDto, description: "The month's own days only" }) totals!: CalendarTotalsDto;
}

/**
 * A day's colour (PLAN.md §7): its net R when every closed trade has R; when one has none, R can't be
 * summed with it, so the day's net money, the figure shown; none when that money leaves a trade out.
 */
export function dayResult(closed: readonly JournalTrade[], net: AmountsDto): "win" | "loss" | "breakeven" | null {
  if (closed.length === 0) return null;
  if (closed.every((t) => t.realizedR != null)) return resultOf({ realizedR: net.r, netPnl: null });
  return net.unconvertedTrades > 0 ? null : resultOf({ realizedR: null, netPnl: net.money });
}

/** Days of a month with their results and reviews (PLAN.md §7), as the Calendar shows them. */
@ApiTags("calendar")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("calendar")
export class CalendarController {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(JournalData) private readonly data: JournalData,
  ) {}

  @Get()
  @ApiOkResponse({ type: CalendarDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiNotFoundResponse({ type: ProblemDto, description: "folderId is not one of the user's folders" })
  async get(@Session() session: UserSession, @Query() q: CalendarQuery): Promise<CalendarDto> {
    if (q.from || q.to) throw new BadRequestException({ code: "bad_request", detail: "Use month, not from or to" });
    const userId = session.user.id;
    const settings = await this.data.userSettings(userId);
    const tz = settings.timezone;
    const month = Temporal.PlainYearMonth.from(q.month);
    const first = month.toPlainDate({ day: 1 });
    const last = month.toPlainDate({ day: month.daysInMonth });
    const gridStart = first.subtract({ days: first.dayOfWeek - 1 });
    const gridEnd = last.add({ days: 7 - last.dayOfWeek });

    const list = await this.data.trades(await this.data.where(userId, { ...q, from: gridStart.toString(), to: gridEnd.toString() }, tz), settings);
    const reviews = await this.db
      .select({ date: dailyReviews.date, reviewedAt: dailyReviews.reviewedAt })
      .from(dailyReviews)
      .where(and(eq(dailyReviews.userId, userId), between(dailyReviews.date, gridStart.toString(), gridEnd.toString())));
    const reviewBy = new Map(reviews.map((r) => [r.date, r.reviewedAt != null]));
    const byDay = new Map<string, JournalTrade[]>();
    for (const t of list) byDay.set(t.day, [...(byDay.get(t.day) ?? []), t]);

    const days: CalendarDayDto[] = [];
    for (let d = gridStart; Temporal.PlainDate.compare(d, gridEnd) <= 0; d = d.add({ days: 1 })) {
      const date = d.toString();
      const own = byDay.get(date) ?? [];
      const closed = own.filter((t) => t.status === "closed");
      const net = amountsOf(own);
      days.push({
        date,
        inMonth: d.month === month.month,
        trades: own.length,
        closed: closed.length,
        wins: closed.filter((t) => t.result === "win").length,
        losses: closed.filter((t) => t.result === "loss").length,
        net,
        result: dayResult(closed, net),
        ruleBroken: own.filter((t) => t.ruleBreaks.length > 0).length,
        reviewWritten: reviewBy.has(date),
        reviewed: reviewBy.get(date) === true,
      });
    }

    const weeks: CalendarWeekDto[] = [];
    for (let i = 0; i < days.length; i += 7) {
      const week = days.slice(i, i + 7);
      const members = week.flatMap((d) => byDay.get(d.date) ?? []);
      weeks.push({
        isoWeek: Temporal.PlainDate.from(week[0]!.date).weekOfYear ?? 0,
        from: week[0]!.date,
        to: week[6]!.date,
        trades: members.length,
        closed: members.filter((t) => t.status === "closed").length,
        net: amountsOf(members),
      });
    }

    const inMonth = days.filter((d) => d.inMonth);
    const monthTrades = inMonth.flatMap((d) => byDay.get(d.date) ?? []);
    const closed = monthTrades.filter((t) => t.status === "closed");
    const wins = closed.filter((t) => t.result === "win").length;
    const traded = inMonth.filter((d) => d.trades > 0);
    return {
      month: q.month,
      today: Temporal.Now.plainDateISO(tz).toString(),
      units: unitsOf(settings),
      days,
      weeks,
      totals: {
        trades: monthTrades.length,
        closed: closed.length,
        net: amountsOf(monthTrades),
        winRate: percent(wins, closed.length)?.toFixed(1) ?? null,
        tradingDays: traded.length,
        greenDays: inMonth.filter((d) => d.result === "win").length,
        redDays: inMonth.filter((d) => d.result === "loss").length,
        reviewedDays: traded.filter((d) => d.reviewed).length,
        ruleBroken: monthTrades.filter((t) => t.ruleBreaks.length > 0).length,
      },
    };
  }
}
