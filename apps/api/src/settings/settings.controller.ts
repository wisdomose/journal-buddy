import { Body, Controller, Get, Headers, Inject, Put, Res } from "@nestjs/common";
import { ApiBadRequestResponse, ApiBearerAuth, ApiOkResponse, ApiProperty, ApiPropertyOptional, ApiTags, ApiUnauthorizedResponse } from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { IsBoolean, IsIn, Matches } from "class-validator";
import { eq, sql } from "drizzle-orm";
import type { FastifyReply } from "fastify";
import { Temporal } from "temporal-polyfill";
import { SESSIONS } from "../calc/index.js";
import { ApiETag, ApiIfMatch, ifMatchVersion, versionConflict } from "../common/concurrency.js";
import { ProblemDto } from "../common/problem.dto.js";
import { userTransaction } from "../common/user-lock.js";
import { IsOptionalNotNull, IsTimeZone } from "../common/validation.js";
import { DATABASE, type Database } from "../db/client.js";
import { displayUnit, trades, userSettings } from "../db/schema/index.js";
import { RuleBreaksService } from "../trades/rule-breaks.service.js";
import { sessionTimesOn, SettingsService, type UserSettingsRow } from "./settings.service.js";

export class SessionTimesDto {
  @ApiProperty({ enum: SESSIONS }) session!: (typeof SESSIONS)[number];
  @ApiProperty({ example: "09:00", description: "Start today, on the user's clock" }) start!: string;
  @ApiProperty({ example: "18:00", description: "End today (excluded), on the user's clock" }) end!: string;
}

export class SettingsDto {
  @ApiProperty({ example: "Africa/Lagos", description: "IANA time zone; the trading day starts at midnight here" }) timezone!: string;
  @ApiProperty({ enum: displayUnit.enumValues }) displayUnit!: (typeof displayUnit.enumValues)[number];
  @ApiProperty({ example: "USD" }) baseCurrency!: string;
  @ApiProperty({ description: "Last month's report is made on the 1st (in the user's time zone)" }) monthlyReports!: boolean;
  @ApiProperty() version!: number;
  @ApiProperty({ type: [SessionTimesDto], description: "Today's built-in session hours in the user's zone (read-only)" }) sessionTimes!: SessionTimesDto[];
}

export class PutSettingsDto {
  @ApiProperty({ example: "Africa/Lagos" }) @IsTimeZone() timezone!: string;
  @ApiProperty({ enum: displayUnit.enumValues }) @IsIn(displayUnit.enumValues) displayUnit!: (typeof displayUnit.enumValues)[number];
  @ApiProperty({ example: "USD" }) @Matches(/^[A-Z]{3,5}$/, { message: "baseCurrency must be a currency code such as USD" }) baseCurrency!: string;
  @ApiPropertyOptional({ description: "Left out: unchanged" }) @IsOptionalNotNull() @IsBoolean() monthlyReports?: boolean;
}

/** The settings as the app reads them (also by GET /sync). */
export function settingsDto(row: UserSettingsRow): SettingsDto {
  return {
    timezone: row.timezone,
    displayUnit: row.displayUnit,
    baseCurrency: row.baseCurrency,
    monthlyReports: row.monthlyReports,
    version: row.version,
    sessionTimes: sessionTimesOn(Temporal.Now.plainDateISO(row.timezone), row.timezone),
  };
}

@ApiTags("settings")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("settings")
export class SettingsController {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(SettingsService) private readonly settings: SettingsService,
    @Inject(RuleBreaksService) private readonly ruleBreaks: RuleBreaksService,
  ) {}

  /** The user's settings; created with the defaults on first access. */
  @Get()
  @ApiETag()
  @ApiOkResponse({ type: SettingsDto })
  async get(@Session() session: UserSession, @Res({ passthrough: true }) reply: FastifyReply): Promise<SettingsDto> {
    const row = await this.settings.get(session.user.id);
    void reply.header("etag", `"${row.version}"`);
    return settingsDto(row);
  }

  /** Replaces the settings (monthlyReports: left out, unchanged). A new time zone moves trading days, so every trade's rule breaks are recomputed. */
  @Put()
  @ApiETag()
  @ApiOkResponse({ type: SettingsDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiIfMatch(SettingsDto)
  async put(
    @Session() session: UserSession,
    @Body() body: PutSettingsDto,
    @Headers("if-match") ifMatchHeader: string | undefined,
    @Res({ passthrough: true }) reply: FastifyReply,
  ): Promise<SettingsDto> {
    const userId = session.user.id;
    const ifMatch = ifMatchVersion(ifMatchHeader);
    const row = await userTransaction(this.db, userId, async (tx) => {
      const current = await this.settings.get(userId, tx);
      if (ifMatch != null && ifMatch !== current.version) throw versionConflict(settingsDto(current));
      const [updated] = await tx
        .update(userSettings)
        .set({ timezone: body.timezone, displayUnit: body.displayUnit, baseCurrency: body.baseCurrency,
          ...(body.monthlyReports !== undefined ? { monthlyReports: body.monthlyReports } : {}),
          version: sql`${userSettings.version} + 1` })
        .where(eq(userSettings.userId, userId))
        .returning();
      if (current.timezone !== body.timezone) {
        await this.ruleBreaks.recompute(userId, { all: true }, tx);
        // Every trade's trading day moved: GET /sync sends them all again (PLAN.md §9).
        await tx.update(trades).set({ syncSeq: 0 }).where(eq(trades.userId, userId));
      }
      return updated!;
    });
    void reply.header("etag", `"${row.version}"`);
    return settingsDto(row);
  }
}
