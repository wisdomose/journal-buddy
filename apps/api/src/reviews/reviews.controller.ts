import { BadRequestException, Body, Controller, Get, Headers, Inject, Param, Put, Res } from "@nestjs/common";
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiCreatedResponse,
  ApiOkResponse,
  ApiParam,
  ApiProperty,
  ApiPropertyOptional,
  ApiTags,
  ApiUnauthorizedResponse,
} from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { IsInt, IsISO8601, IsOptional, IsString, Max, MaxLength, Min } from "class-validator";
import { and, asc, eq, gte, isNull, lt, sql } from "drizzle-orm";
import type { FastifyReply } from "fastify";
import { Temporal } from "temporal-polyfill";
import { ApiETag, ApiIfMatch, ifMatchVersion, versionConflict } from "../common/concurrency.js";
import { ProblemDto } from "../common/problem.dto.js";
import { userTransaction } from "../common/user-lock.js";
import { YMD } from "../common/validation.js";
import { DATABASE, type Database, type Tx } from "../db/client.js";
import { dailyReviews, trades } from "../db/schema/index.js";
import { SettingsService } from "../settings/settings.service.js";
import { dayBounds } from "../trades/rule-breaks.service.js";

type ReviewRow = typeof dailyReviews.$inferSelect;
const TEXT_FIELDS = ["planBias", "planNews", "planLimits", "wentWell", "wentWrong", "doDifferently"] as const;
const SCORE_FIELDS = ["sleep", "focus", "patience"] as const;

export class ReviewDayDto {
  @ApiProperty({ description: "Trades opened that trading day" }) trades!: number;
  @ApiProperty() closed!: number;
  @ApiProperty({ description: "Sum of realized R of the closed ones" }) netR!: string;
  @ApiProperty({ type: [String], format: "uuid", description: "Opened that day, in order" }) tradeIds!: string[];
}

export class DailyReviewDto {
  @ApiProperty({ format: "date" }) date!: string;
  @ApiProperty({ description: "false: nothing written for this day yet (fields null, version 0)" }) exists!: boolean;
  @ApiProperty({ description: "0 when nothing is saved yet" }) version!: number;
  @ApiProperty({ type: String, nullable: true }) planBias!: string | null;
  @ApiProperty({ type: String, nullable: true }) planNews!: string | null;
  @ApiProperty({ type: String, nullable: true }) planLimits!: string | null;
  @ApiProperty({ type: String, nullable: true }) wentWell!: string | null;
  @ApiProperty({ type: String, nullable: true }) wentWrong!: string | null;
  @ApiProperty({ type: String, nullable: true }) doDifferently!: string | null;
  @ApiProperty({ type: Number, nullable: true, minimum: 1, maximum: 5 }) sleep!: number | null;
  @ApiProperty({ type: Number, nullable: true, minimum: 1, maximum: 5 }) focus!: number | null;
  @ApiProperty({ type: Number, nullable: true, minimum: 1, maximum: 5 }) patience!: number | null;
  @ApiProperty({ format: "date-time", nullable: true, type: String, description: "Set by \"Mark reviewed\"" }) reviewedAt!: string | null;
  @ApiProperty({ format: "date-time", nullable: true, type: String, description: "The clientUpdatedAt of the last write" }) clientUpdatedAt!: string | null;
  @ApiProperty({ type: ReviewDayDto }) day!: ReviewDayDto;
}

/** The whole review: fields left out become empty. */
export class PutDailyReviewDto {
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(5000) planBias?: string | null;
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(5000) planNews?: string | null;
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(5000) planLimits?: string | null;
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(5000) wentWell?: string | null;
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(5000) wentWrong?: string | null;
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(5000) doDifferently?: string | null;
  @ApiPropertyOptional({ type: Number, nullable: true }) @IsOptional() @IsInt() @Min(1) @Max(5) sleep?: number | null;
  @ApiPropertyOptional({ type: Number, nullable: true }) @IsOptional() @IsInt() @Min(1) @Max(5) focus?: number | null;
  @ApiPropertyOptional({ type: Number, nullable: true }) @IsOptional() @IsInt() @Min(1) @Max(5) patience?: number | null;
  @ApiPropertyOptional({ format: "date-time", nullable: true, type: String }) @IsOptional() @IsISO8601({ strict: true }) reviewedAt?: string | null;
  @ApiProperty({ format: "date-time", description: "When the phone last changed the review. Resending the same value is a replay and changes nothing" })
  @IsISO8601({ strict: true })
  clientUpdatedAt!: string;
}

function parseDate(date: string): string {
  try {
    if (YMD.test(date)) return Temporal.PlainDate.from(date, { overflow: "reject" }).toString();
  } catch {
    // fall through
  }
  throw new BadRequestException({ code: "bad_date", detail: "Date must be YYYY-MM-DD" });
}

/** A day's review (or empty fields) with that trading day's trades (also read by GET /sync). */
export async function reviewDto(tx: Tx, userId: string, date: string, row: ReviewRow | undefined, timeZone: string): Promise<DailyReviewDto> {
  const { start, end } = dayBounds(date, timeZone);
  const dayTrades = await tx
    .select({ id: trades.id, status: trades.status, realizedR: trades.realizedR })
    .from(trades)
    .where(and(eq(trades.userId, userId), isNull(trades.deletedAt), gte(trades.openedAt, start), lt(trades.openedAt, end)))
    .orderBy(asc(trades.openedAt), asc(trades.id));
  const [{ netR }] = (await tx
    .select({ netR: sql<string>`coalesce(sum(${trades.realizedR}) filter (where ${trades.status} = 'closed'), 0)::text` })
    .from(trades)
    .where(and(eq(trades.userId, userId), isNull(trades.deletedAt), gte(trades.openedAt, start), lt(trades.openedAt, end)))) as [{ netR: string }];
  const day = { trades: dayTrades.length, closed: dayTrades.filter((t) => t.status === "closed").length, netR, tradeIds: dayTrades.map((t) => t.id) };
  const fields = Object.fromEntries([...TEXT_FIELDS, ...SCORE_FIELDS].map((f) => [f, row?.[f] ?? null])) as Pick<DailyReviewDto, (typeof TEXT_FIELDS)[number] | (typeof SCORE_FIELDS)[number]>;
  return {
    date,
    exists: row != null,
    version: row?.version ?? 0,
    ...fields,
    reviewedAt: row?.reviewedAt?.toISOString() ?? null,
    clientUpdatedAt: row?.clientUpdatedAt?.toISOString() ?? null,
    day,
  };
}

@ApiTags("reviews")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("reviews")
export class ReviewsController {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(SettingsService) private readonly settings: SettingsService,
  ) {}

  private async dto(userId: string, date: string, row: ReviewRow | undefined, tx: Tx = this.db): Promise<DailyReviewDto> {
    return reviewDto(tx, userId, date, row, await this.settings.timeZone(userId));
  }

  /** The day's review (or empty fields if none), with the day's trades. */
  @Get(":date")
  @ApiETag()
  @ApiParam({ name: "date", format: "date", description: "A trading day, YYYY-MM-DD" })
  @ApiOkResponse({ type: DailyReviewDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  async get(@Session() session: UserSession, @Param("date") rawDate: string, @Res({ passthrough: true }) reply: FastifyReply): Promise<DailyReviewDto> {
    const date = parseDate(rawDate);
    const [row] = await this.db.select().from(dailyReviews).where(and(eq(dailyReviews.userId, session.user.id), eq(dailyReviews.date, date)));
    const dto = await this.dto(session.user.id, date, row);
    void reply.header("etag", `"${dto.version}"`);
    return dto;
  }

  /**
   * Writes the whole review. A day with no review takes it without If-Match; once one exists,
   * If-Match must name its version (else 409 with the server's copy). Sending the same
   * `clientUpdatedAt` again is a replay: 200 with the review as it is, nothing changed.
   */
  @Put(":date")
  @ApiETag()
  @ApiParam({ name: "date", format: "date" })
  @ApiOkResponse({ type: DailyReviewDto, description: "Updated" })
  @ApiCreatedResponse({ type: DailyReviewDto, description: "Created" })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiIfMatch(DailyReviewDto)
  async put(
    @Session() session: UserSession,
    @Param("date") rawDate: string,
    @Body() body: PutDailyReviewDto,
    @Headers("if-match") ifMatchHeader: string | undefined,
    @Res({ passthrough: true }) reply: FastifyReply,
  ): Promise<DailyReviewDto> {
    const userId = session.user.id;
    const date = parseDate(rawDate);
    const ifMatch = ifMatchVersion(ifMatchHeader);
    const values = {
      ...Object.fromEntries(TEXT_FIELDS.map((f) => [f, body[f]?.trim() ? body[f] : null])),
      ...Object.fromEntries(SCORE_FIELDS.map((f) => [f, body[f] ?? null])),
      reviewedAt: body.reviewedAt ? new Date(body.reviewedAt) : null,
      clientUpdatedAt: new Date(body.clientUpdatedAt),
    } as Partial<ReviewRow>;
    const { dto, created } = await userTransaction(this.db, userId, async (tx) => {
      const [current] = await tx
        .select()
        .from(dailyReviews)
        .where(and(eq(dailyReviews.userId, userId), eq(dailyReviews.date, date)));
      if (current) {
        // The same write sent again (the queue retrying after a lost response): nothing to do.
        if (current.clientUpdatedAt?.getTime() === Date.parse(body.clientUpdatedAt)) return { dto: await this.dto(userId, date, current, tx), created: false };
        if (ifMatch !== current.version) throw versionConflict(await this.dto(userId, date, current, tx));
        const [row] = await tx
          .update(dailyReviews)
          .set({ ...values, version: sql`${dailyReviews.version} + 1` })
          .where(eq(dailyReviews.id, current.id))
          .returning();
        return { dto: await this.dto(userId, date, row, tx), created: false };
      }
      const [row] = await tx.insert(dailyReviews).values({ ...values, userId, date }).onConflictDoNothing().returning();
      if (!row) {
        const [other] = await tx.select().from(dailyReviews).where(and(eq(dailyReviews.userId, userId), eq(dailyReviews.date, date)));
        throw versionConflict(await this.dto(userId, date, other, tx));
      }
      return { dto: await this.dto(userId, date, row, tx), created: true };
    });
    void reply.status(created ? 201 : 200).header("etag", `"${dto.version}"`);
    return dto;
  }
}
