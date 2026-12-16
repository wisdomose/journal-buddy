import { ApiPropertyOptional } from "@nestjs/swagger";
import { Type } from "class-transformer";
import { ArrayMaxSize, IsArray, IsBoolean, IsIn, IsInt, IsOptional, IsString, IsUUID, Max, MaxLength, Min } from "class-validator";
import { and, eq, gte, inArray, isNull, lt, type SQL, sql } from "drizzle-orm";
import { Temporal } from "temporal-polyfill";
import { SESSIONS } from "../calc/index.js";
import { PageQuery } from "../common/pagination.js";
import { IsPlainDate, ToArray, ToBoolean } from "../common/validation.js";
import { trades, tradeTags } from "../db/schema/index.js";
import { dayBounds } from "./rule-breaks.service.js";

export const TRADE_RESULTS = ["win", "loss", "breakeven", "open"] as const;
export type TradeResult = (typeof TRADE_RESULTS)[number];

/**
 * What decides a closed trade's result: its realized R, or its net P&L when it has no R (an imported
 * trade with no stop loss). Win above 0, loss below, breakeven at 0.
 */
export const resultValue = () => sql`coalesce(${trades.realizedR}, ${trades.netPnl})`;

/**
 * What a folder saves (folders.filter) and what GET /trades filters by. Lists combine with AND
 * between fields and OR within one.
 */
export class TradeFilterDto {
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @ArrayMaxSize(100) @IsUUID("all", { each: true }) accountIds?: string[];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @ArrayMaxSize(100) @IsUUID("all", { each: true }) instrumentIds?: string[];
  @ApiPropertyOptional({ enum: SESSIONS, isArray: true }) @IsOptional() @ToArray() @IsArray() @IsIn(SESSIONS, { each: true }) sessions?: (typeof SESSIONS)[number][];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @ArrayMaxSize(100) @IsUUID("all", { each: true }) setupIds?: string[];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @ArrayMaxSize(100) @IsUUID("all", { each: true }) variantIds?: string[];
  @ApiPropertyOptional({ type: [String], format: "uuid", description: "Trades carrying any of these tags" })
  @IsOptional()
  @ToArray()
  @IsArray()
  @ArrayMaxSize(100)
  @IsUUID("all", { each: true })
  tagIds?: string[];
  @ApiPropertyOptional({ enum: TRADE_RESULTS, description: "By realized R (net P&L for a trade without a stop): win > 0, loss < 0, breakeven = 0; open: not closed yet" })
  @IsOptional()
  @IsIn(TRADE_RESULTS)
  result?: TradeResult;
  @ApiPropertyOptional({ description: "true: only trades breaking a rule; false: only trades breaking none" }) @IsOptional() @ToBoolean() @IsBoolean() ruleBroken?: boolean;
  @ApiPropertyOptional({ description: "Opened in the last N trading days, today included (user's time zone)", minimum: 1, maximum: 3660 })
  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(3660)
  lastDays?: number;
}

export class TradeListQuery extends PageQuery {
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @IsUUID("all", { each: true }) accountId?: string[];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @IsUUID("all", { each: true }) instrumentId?: string[];
  @ApiPropertyOptional({ enum: SESSIONS, isArray: true }) @IsOptional() @ToArray() @IsArray() @IsIn(SESSIONS, { each: true }) session?: (typeof SESSIONS)[number][];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @IsUUID("all", { each: true }) setupId?: string[];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @IsUUID("all", { each: true }) variantId?: string[];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptional() @ToArray() @IsArray() @IsUUID("all", { each: true }) tagId?: string[];
  @ApiPropertyOptional({ enum: TRADE_RESULTS }) @IsOptional() @IsIn(TRADE_RESULTS) result?: TradeResult;
  @ApiPropertyOptional() @IsOptional() @ToBoolean() @IsBoolean() ruleBroken?: boolean;
  @ApiPropertyOptional({ format: "date", description: "First trading day (user's time zone), inclusive" }) @IsOptional() @IsPlainDate() from?: string;
  @ApiPropertyOptional({ format: "date", description: "Last trading day (user's time zone), inclusive" }) @IsOptional() @IsPlainDate() to?: string;
  @ApiPropertyOptional({ format: "uuid", description: "Also apply this folder's saved filter" }) @IsOptional() @IsUUID() folderId?: string;
  @ApiPropertyOptional({ description: "Full-text search over notes (English)" }) @IsOptional() @IsString() @MaxLength(200) q?: string;
}

/** The SQL conditions for a filter, live trades of `userId` only. */
export function tradeFilterSql(userId: string, f: TradeFilterDto & { from?: string; to?: string; q?: string }, timeZone: string, today?: Temporal.PlainDate): SQL[] {
  const where: SQL[] = [eq(trades.userId, userId), isNull(trades.deletedAt)];
  if (f.accountIds?.length) where.push(inArray(trades.accountId, f.accountIds));
  if (f.instrumentIds?.length) where.push(inArray(trades.instrumentId, f.instrumentIds));
  if (f.sessions?.length) where.push(inArray(trades.session, f.sessions));
  if (f.setupIds?.length) where.push(inArray(trades.setupId, f.setupIds));
  if (f.variantIds?.length) where.push(inArray(trades.variantId, f.variantIds));
  if (f.tagIds?.length) {
    where.push(sql`exists (select 1 from ${tradeTags} where ${tradeTags.tradeId} = ${trades.id} and ${inArray(tradeTags.tagId, f.tagIds)})`);
  }
  switch (f.result) {
    case "win": where.push(and(eq(trades.status, "closed"), sql`${resultValue()} > 0`)!); break;
    case "loss": where.push(and(eq(trades.status, "closed"), sql`${resultValue()} < 0`)!); break;
    case "breakeven": where.push(and(eq(trades.status, "closed"), sql`${resultValue()} = 0`)!); break;
    case "open": where.push(eq(trades.status, "open")); break;
  }
  if (f.ruleBroken === true) where.push(sql`cardinality(${trades.ruleBreaks}) > 0`);
  if (f.ruleBroken === false) where.push(sql`cardinality(${trades.ruleBreaks}) = 0`);
  const day = today ?? Temporal.Now.plainDateISO(timeZone);
  if (f.lastDays != null) where.push(gte(trades.openedAt, dayBounds(day.subtract({ days: f.lastDays - 1 }).toString(), timeZone).start));
  if (f.from) where.push(gte(trades.openedAt, dayBounds(f.from, timeZone).start));
  if (f.to) where.push(lt(trades.openedAt, dayBounds(f.to, timeZone).end));
  if (f.q?.trim()) where.push(sql`${trades.search} @@ websearch_to_tsquery('english', ${f.q.trim()})`);
  return where;
}

/** The query's own filter fields, as a TradeFilterDto. */
export function filterOfQuery(q: TradeListQuery): TradeFilterDto & { from?: string; to?: string; q?: string } {
  return {
    accountIds: q.accountId,
    instrumentIds: q.instrumentId,
    sessions: q.session,
    setupIds: q.setupId,
    variantIds: q.variantId,
    tagIds: q.tagId,
    result: q.result,
    ruleBroken: q.ruleBroken,
    from: q.from,
    to: q.to,
    q: q.q,
  };
}
