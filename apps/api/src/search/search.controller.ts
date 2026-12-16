import { BadRequestException, Controller, Get, Inject, Query } from "@nestjs/common";
import { ApiBadRequestResponse, ApiBearerAuth, ApiOkResponse, ApiProperty, ApiPropertyOptional, ApiTags, ApiUnauthorizedResponse } from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { Type } from "class-transformer";
import { IsInt, IsOptional, IsString, Max, MaxLength, Min, MinLength } from "class-validator";
import { and, eq, inArray, isNull, type SQL, sql } from "drizzle-orm";
import { dec, DIRECTIONS } from "../calc/index.js";
import { ProblemDto } from "../common/problem.dto.js";
import { DATABASE, type Database } from "../db/client.js";
import { qualified } from "../common/sql.js";
import { dailyReviews, instruments, setups, setupVariants, tags, trades, tradeTags } from "../db/schema/index.js";
import { NullableAmountsDto } from "../analytics/analytics.dto.js";
import { JournalData, type JournalTrade } from "../analytics/journal-data.js";

export class SearchQuery {
  @ApiProperty({ example: "moved stop", description: "Words to find; each matches as a prefix (\"mov\" finds \"moved\")" })
  @IsString()
  @MinLength(1)
  @MaxLength(200)
  q!: string;
  @ApiPropertyOptional({ minimum: 1, maximum: 50, default: 20, description: "Most results per section" }) @IsOptional() @Type(() => Number) @IsInt() @Min(1) @Max(50) limit?: number;
}

export const MATCH_FIELDS = ["notes", "symbol", "setup", "tag"] as const;

export class SearchTradeDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ example: "GBPJPY" }) symbol!: string;
  @ApiProperty({ enum: DIRECTIONS }) direction!: (typeof DIRECTIONS)[number];
  @ApiProperty({ enum: ["open", "closed"] }) status!: "open" | "closed";
  @ApiProperty({ type: String, nullable: true }) setupName!: string | null;
  @ApiProperty({ type: String, nullable: true }) variantKey!: string | null;
  @ApiProperty({ format: "date-time" }) openedAt!: string;
  @ApiProperty({ format: "date", description: "Trading day opened" }) day!: string;
  @ApiProperty({ enum: ["win", "loss", "breakeven"], nullable: true }) result!: "win" | "loss" | "breakeven" | null;
  @ApiProperty({ type: NullableAmountsDto, description: "null while open" }) amounts!: NullableAmountsDto;
  @ApiProperty({ enum: MATCH_FIELDS, isArray: true, description: "What matched" }) matched!: (typeof MATCH_FIELDS)[number][];
  @ApiProperty({ type: String, nullable: true, example: "moved stop to breakeven too early", description: "The matching part of the notes" }) snippet!: string | null;
}

export class SearchTradesDto {
  @ApiProperty({ description: "Every matching trade" }) total!: number;
  @ApiProperty({ type: [SearchTradeDto], description: "Best match first" }) items!: SearchTradeDto[];
}

export class SearchReviewDto {
  @ApiProperty({ format: "date" }) date!: string;
  @ApiProperty({ example: "Stop moving the stop. Set it and walk away." }) snippet!: string;
}

export class SearchReviewsDto {
  @ApiProperty() total!: number;
  @ApiProperty({ type: [SearchReviewDto], description: "Best match first" }) items!: SearchReviewDto[];
}

export class SearchTagDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ enum: ["mood", "mistake"] }) kind!: "mood" | "mistake";
  @ApiProperty({ example: "Moved stop" }) name!: string;
  @ApiProperty({ description: "Live trades with the tag" }) trades!: number;
  @ApiProperty({ example: "-4.20", description: "Σ realized R of its closed trades" }) netR!: string;
}

export class SearchDto {
  @ApiProperty() q!: string;
  @ApiProperty({ type: SearchTradesDto }) trades!: SearchTradesDto;
  @ApiProperty({ type: SearchReviewsDto, description: "Daily reviews, all six text fields" }) reviews!: SearchReviewsDto;
  @ApiProperty({ type: [SearchTagDto], description: "Tags whose name matches" }) tags!: SearchTagDto[];
}

/** The words of a query, letters and digits only, at most 8. */
export function searchWords(q: string): string[] {
  return (q.normalize("NFKC").toLowerCase().match(/[\p{L}\p{N}]+/gu) ?? []).slice(0, 8);
}

const REVIEW_TEXT = sql.raw(
  ["plan_bias", "plan_news", "plan_limits", "went_well", "went_wrong", "do_differently"].map((c) => `coalesce("daily_reviews"."${c}", '')`).join(" || ' ' || "),
);
const HEADLINE = 'MaxFragments=1, MaxWords=14, MinWords=4, StartSel="", StopSel="", FragmentDelimiter=" … "';

/**
 * Search (PLAN.md §7): Postgres full-text over trade notes and reviews (the stored English tsvector
 * columns), plus a trade's instrument, setup and variant names and tags. Every word must match, as a
 * prefix; ranked by ts_rank, with a symbol, setup or tag match counting as a strong hit.
 */
@ApiTags("search")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("search")
export class SearchController {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(JournalData) private readonly data: JournalData,
  ) {}

  @Get()
  @ApiOkResponse({ type: SearchDto })
  @ApiBadRequestResponse({ type: ProblemDto, description: "bad_query: no letters or digits to search for" })
  async search(@Session() session: UserSession, @Query() query: SearchQuery): Promise<SearchDto> {
    const userId = session.user.id;
    const words = searchWords(query.q);
    if (words.length === 0) throw new BadRequestException({ code: "bad_query", detail: "Nothing to search for" });
    const limit = query.limit ?? 20;
    const tsq = sql`to_tsquery('english', ${words.map((w) => `${w}:*`).join(" & ")})`;
    const symbolHit = sql`(${sql.join(words.map((w) => sql`${instruments.symbol} ilike ${`${w}%`}`), sql` or `)})`;
    const setupHit = sql`to_tsvector('english', coalesce(${setups.name}, '') || ' ' || coalesce(${setupVariants.name}, '')) @@ ${tsq}`;
    const tagHit = sql`exists (select 1 from ${tradeTags} join ${tags} on ${qualified(tags.id)} = ${qualified(tradeTags.tagId)} where ${qualified(tradeTags.tradeId)} = ${qualified(trades.id)} and to_tsvector('english', ${qualified(tags.name)}) @@ ${tsq})`;
    const notesHit = sql`${trades.search} @@ ${tsq}`;
    const matchAny: SQL = sql`(${notesHit} or ${symbolHit} or ${setupHit} or ${tagHit})`;
    const base = and(eq(trades.userId, userId), isNull(trades.deletedAt), matchAny);

    const hits = await this.db
      .select({
        id: trades.id,
        notes: sql<boolean>`${notesHit}`,
        symbol: sql<boolean>`${symbolHit}`,
        setup: sql<boolean>`${setupHit}`,
        tag: sql<boolean>`${tagHit}`,
        snippet: sql<string | null>`case when ${notesHit} then ts_headline('english', ${trades.notes}, ${tsq}, ${HEADLINE}) end`,
        total: sql<number>`(count(*) over ())::int`,
      })
      .from(trades)
      .innerJoin(instruments, eq(instruments.id, trades.instrumentId))
      .leftJoin(setups, eq(setups.id, trades.setupId))
      .leftJoin(setupVariants, eq(setupVariants.id, trades.variantId))
      .where(base)
      .orderBy(
        sql`(ts_rank(${trades.search}, ${tsq}) + case when ${symbolHit} then 1 else 0 end + case when ${setupHit} then 0.5 else 0 end + case when ${tagHit} then 0.5 else 0 end) desc`,
        sql`${trades.openedAt} desc`,
        sql`${trades.id} desc`,
      )
      .limit(limit);

    const settings = await this.data.userSettings(userId);
    const loaded = hits.length ? await this.data.trades([eq(trades.userId, userId), inArray(trades.id, hits.map((h) => h.id))], settings) : [];
    const byId = new Map(loaded.map((t) => [t.id, t]));
    const items = hits.flatMap((h) => {
      const t: JournalTrade | undefined = byId.get(h.id);
      if (!t) return [];
      return [
        {
          id: t.id,
          symbol: t.symbol,
          direction: t.direction,
          status: t.status,
          setupName: t.setupName,
          variantKey: t.variantKey,
          openedAt: t.openedAt.toISOString(),
          day: t.day,
          result: t.result,
          amounts: t.status === "closed" ? { r: t.realizedR, money: t.money, pips: t.pips } : { r: null, money: null, pips: null },
          matched: MATCH_FIELDS.filter((f) => h[f]),
          snippet: h.snippet,
        },
      ];
    });

    const reviewHit = sql`${dailyReviews.search} @@ ${tsq}`;
    const reviews = await this.db
      .select({
        date: dailyReviews.date,
        snippet: sql<string>`ts_headline('english', ${REVIEW_TEXT}, ${tsq}, ${HEADLINE})`,
        total: sql<number>`(count(*) over ())::int`,
      })
      .from(dailyReviews)
      .where(and(eq(dailyReviews.userId, userId), reviewHit))
      .orderBy(sql`ts_rank(${dailyReviews.search}, ${tsq}) desc`, sql`${dailyReviews.date} desc`)
      .limit(limit);

    const tagRows = await this.db
      .select({
        id: tags.id,
        kind: tags.kind,
        name: tags.name,
        trades: sql<number>`(select count(*) from ${tradeTags} join ${trades} on ${qualified(trades.id)} = ${qualified(tradeTags.tradeId)} where ${qualified(tradeTags.tagId)} = ${qualified(tags.id)} and ${qualified(trades.deletedAt)} is null)::int`,
        netR: sql<string>`(select coalesce(sum(${qualified(trades.realizedR)}), 0) from ${tradeTags} join ${trades} on ${qualified(trades.id)} = ${qualified(tradeTags.tradeId)} where ${qualified(tradeTags.tagId)} = ${qualified(tags.id)} and ${qualified(trades.deletedAt)} is null and ${qualified(trades.status)} = 'closed')::text`,
      })
      .from(tags)
      .where(and(eq(tags.userId, userId), sql`(to_tsvector('english', ${tags.name}) @@ ${tsq} or ${sql.join(words.map((w) => sql`${tags.name} ilike ${`${w}%`}`), sql` or `)})`))
      .orderBy(tags.kind, tags.position, tags.name)
      .limit(limit);

    return {
      q: query.q,
      trades: { total: hits[0]?.total ?? 0, items },
      reviews: { total: reviews[0]?.total ?? 0, items: reviews.map((r) => ({ date: r.date, snippet: r.snippet })) },
      tags: tagRows.map((r) => ({ ...r, netR: dec(r.netR).toFixed(2) })),
    };
  }
}
