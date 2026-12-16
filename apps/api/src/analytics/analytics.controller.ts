import { Controller, Get, Inject, Query } from "@nestjs/common";
import { ApiBadRequestResponse, ApiBearerAuth, ApiNotFoundResponse, ApiOkResponse, ApiTags, ApiUnauthorizedResponse } from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { ProblemDto } from "../common/problem.dto.js";
import { BreakdownDto, BreakdownQuery, DistributionDto, DistributionQuery, MistakesDto, SummaryDto } from "./analytics.dto.js";
import { AnalyticsService, breakdownOf, distributionOf, summaryOf, unitsOf } from "./analytics.service.js";
import { AnalyticsFilterQuery, JournalData } from "./journal-data.js";

/**
 * Analytics (PLAN.md §7) over live trades matching the filters. Results are given in R, money (the
 * base currency) and pips; the app shows the unit the user chose. Closed trades count in results;
 * the period is trading days in the user's time zone, by opening day.
 */
@ApiTags("analytics")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@ApiBadRequestResponse({ type: ProblemDto })
@ApiNotFoundResponse({ type: ProblemDto, description: "folderId is not one of the user's folders" })
@Controller("analytics")
export class AnalyticsController {
  constructor(
    @Inject(JournalData) private readonly data: JournalData,
    @Inject(AnalyticsService) private readonly analytics: AnalyticsService,
  ) {}

  private async load(userId: string, q: AnalyticsFilterQuery) {
    const settings = await this.data.userSettings(userId);
    const trades = await this.data.trades(await this.data.where(userId, q, settings.timezone), settings);
    return { settings, trades };
  }

  /** Net, win rate, average R, profit factor, expectancy, rule breaks, streaks, and the equity curve with its "every rule followed" line. */
  @Get("summary")
  @ApiOkResponse({ type: SummaryDto })
  async summary(@Session() session: UserSession, @Query() q: AnalyticsFilterQuery): Promise<SummaryDto> {
    const { settings, trades } = await this.load(session.user.id, q);
    return summaryOf(trades, settings, { from: q.from ?? null, to: q.to ?? null });
  }

  /** Closed trades grouped by session, setup, variant, instrument, weekday, hour or direction. */
  @Get("breakdown")
  @ApiOkResponse({ type: BreakdownDto })
  async breakdown(@Session() session: UserSession, @Query() q: BreakdownQuery): Promise<BreakdownDto> {
    const { settings, trades } = await this.load(session.user.id, q);
    return { units: unitsOf(settings), by: q.by, groups: breakdownOf(trades, q.by, settings.timezone) };
  }

  /** How many closed trades ended at each R. */
  @Get("distribution")
  @ApiOkResponse({ type: DistributionDto })
  async distribution(@Session() session: UserSession, @Query() q: DistributionQuery): Promise<DistributionDto> {
    const { trades } = await this.load(session.user.id, q);
    return distributionOf(trades, q.width ?? "1");
  }

  /** What mistakes cost: mistake tags, rule breaks and checklist rules not followed. */
  @Get("mistakes")
  @ApiOkResponse({ type: MistakesDto })
  async mistakes(@Session() session: UserSession, @Query() q: AnalyticsFilterQuery): Promise<MistakesDto> {
    const userId = session.user.id;
    const { settings, trades } = await this.load(userId, q);
    return this.analytics.mistakes(userId, trades, await this.data.tagNames(userId), unitsOf(settings));
  }
}
