import { ApiProperty, ApiPropertyOptional } from "@nestjs/swagger";
import { Type } from "class-transformer";
import {
  ArrayMaxSize,
  IsArray,
  IsBoolean,
  IsIn,
  IsISO8601,
  IsOptional,
  IsString,
  IsUUID,
  MaxLength,
  ValidateIf,
  ValidateNested,
} from "class-validator";
import { DIRECTIONS, RISK_MODES, RULE_BREAK_KINDS, RULE_KINDS, SESSIONS } from "../calc/index.js";
import { IsDecimalString, IsOptionalNotNull } from "../common/validation.js";
import { dataSource, tagKind, tradeEventKind } from "../db/schema/index.js";

// ── Request ──────────────────────────────────────────────────────────────────────────────────────

export class TradeExitInput {
  @ApiProperty({ format: "uuid", description: "Client-generated UUIDv7; the same exit keeps its id across PUTs" })
  @IsUUID()
  id!: string;

  @ApiProperty({ example: "1.0884" }) @IsDecimalString("price") price!: string;
  @ApiProperty({ example: "1.2", description: "Part of the trade's size closed by this exit" }) @IsDecimalString("quantity") size!: string;
  @ApiProperty({ format: "date-time" }) @IsISO8601({ strict: true }) at!: string;
}

export class RuleCheckInput {
  @ApiPropertyOptional({ format: "uuid", nullable: true, type: String, description: "A Base rule as it is. Exactly one of the two ids." })
  @IsOptional()
  @IsUUID()
  setupRuleId?: string | null;

  @ApiPropertyOptional({ format: "uuid", nullable: true, type: String, description: "A rule the variant added or replaced" })
  @IsOptional()
  @IsUUID()
  variantRuleChangeId?: string | null;

  @ApiProperty() @IsBoolean() followed!: boolean;
}

/**
 * The whole trade as the phone holds it (PLAN.md §9): creating, closing with exits, notes, tags and
 * rule checks all go through this one body. Derived fields are never sent; the server computes them.
 *
 * Sizing: the client sends `size` (what it sized from its risk, or typed as lots). The server keeps
 * that size if it is positive and on the instrument's size step, and computes `riskAmount` from it;
 * `riskMode`/`riskValue` record what the size was worked out from. A size risking more than the
 * setup allows is a rule break, not an error, so an offline trade always syncs.
 */
export class PutTradeDto {
  @ApiProperty({ format: "uuid" }) @IsUUID() accountId!: string;
  @ApiProperty({ format: "uuid" }) @IsUUID() instrumentId!: string;

  @ApiPropertyOptional({ format: "uuid", nullable: true, type: String, description: "null: no setup (no rules or limits checked)" })
  @IsOptional()
  @IsUUID()
  setupId?: string | null;

  @ApiPropertyOptional({ format: "uuid", nullable: true, type: String, description: "Defaults to the setup's main variant" })
  @IsOptional()
  @IsUUID()
  variantId?: string | null;

  @ApiProperty({ enum: DIRECTIONS }) @IsIn(DIRECTIONS) direction!: (typeof DIRECTIONS)[number];
  @ApiProperty({ example: "1.0842" }) @IsDecimalString("price") entryPrice!: string;
  @ApiProperty({ example: "1.0826", description: "The stop now. The first stop sent becomes stopPriceInitial, which R is measured against; later changes are stop moves" })
  @IsDecimalString("price")
  stopPrice!: string;

  @ApiPropertyOptional({ example: "1.0884", nullable: true, type: String })
  @IsOptional()
  @IsDecimalString("price")
  targetPrice?: string | null;

  @ApiProperty({ example: "1.2", description: "Lots or units, on the instrument's size step" }) @IsDecimalString("quantity") size!: string;

  @ApiPropertyOptional({ enum: RISK_MODES, nullable: true, description: "What the size was worked out from. Required (with riskValue) when there is no setup" })
  @IsOptional()
  @IsIn(RISK_MODES)
  riskMode?: (typeof RISK_MODES)[number] | null;

  @ApiPropertyOptional({ example: "0.5", nullable: true, type: String, description: "pct: percent of equity (0.5 = 0.5%); amount: account currency" })
  @ValidateIf((o: PutTradeDto) => o.riskMode != null || o.riskValue != null)
  @IsDecimalString("riskValue")
  riskValue?: string | null;

  @ApiProperty({ format: "date-time" }) @IsISO8601({ strict: true }) openedAt!: string;

  @ApiProperty({ type: [TradeExitInput], description: "Every exit so far (the full set). The trade is closed once they add up to its size" })
  @IsArray()
  @ArrayMaxSize(50)
  @ValidateNested({ each: true })
  @Type(() => TradeExitInput)
  exits!: TradeExitInput[];

  @ApiPropertyOptional({ example: "8.40", description: "A positive cost in the account currency. Default 0" })
  @IsOptionalNotNull()
  @IsDecimalString("fee")
  commission?: string;

  @ApiPropertyOptional({ example: "-1.25", description: "Signed: negative is paid. Default 0" })
  @IsOptionalNotNull()
  @IsDecimalString("fee", { signed: true })
  swapFunding?: string;

  @ApiPropertyOptional({ example: "30", nullable: true, type: String }) @IsOptional() @IsDecimalString("leverage") leverage?: string | null;

  @ApiPropertyOptional({ nullable: true, type: String }) @IsOptional() @IsString() @MaxLength(20_000) notes?: string | null;

  @ApiPropertyOptional({ type: [String], format: "uuid", description: "Mood and mistake tags (the full set). Omitted: unchanged" })
  @IsOptionalNotNull()
  @IsArray()
  @ArrayMaxSize(50)
  @IsUUID("all", { each: true })
  tagIds?: string[];

  @ApiPropertyOptional({
    type: [RuleCheckInput],
    description: "Checks against the trade's checklist (its variant's effective rules). Omitted: unchanged. A rule not listed is not followed",
  })
  @IsOptionalNotNull()
  @IsArray()
  @ArrayMaxSize(100)
  @ValidateNested({ each: true })
  @Type(() => RuleCheckInput)
  ruleChecks?: RuleCheckInput[];

  @ApiProperty({ format: "date-time", description: "When the phone last changed the trade. Resending the same value is a replay and changes nothing" })
  @IsISO8601({ strict: true })
  clientUpdatedAt!: string;
}

// ── Response ─────────────────────────────────────────────────────────────────────────────────────

export class TradeExitDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty() price!: string;
  @ApiProperty() size!: string;
  @ApiProperty({ format: "date-time" }) at!: string;
}

export class TradeRuleCheckDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ format: "uuid", nullable: true, type: String }) setupRuleId!: string | null;
  @ApiProperty({ format: "uuid", nullable: true, type: String }) variantRuleChangeId!: string | null;
  @ApiProperty({ enum: RULE_KINDS }) kind!: (typeof RULE_KINDS)[number];
  @ApiProperty({ description: "The rule's wording when the trade was logged" }) text!: string;
  @ApiProperty() followed!: boolean;
}

export class TradeTagDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ enum: tagKind.enumValues }) kind!: (typeof tagKind.enumValues)[number];
  @ApiProperty() name!: string;
}

export class TradeEventDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ format: "date-time" }) at!: string;
  @ApiProperty({ enum: tradeEventKind.enumValues }) kind!: (typeof tradeEventKind.enumValues)[number];
  @ApiProperty({
    type: "object",
    additionalProperties: true,
    description: "opened: {entryPrice, stopPrice, size}. stop_moved: {from, to}. partial: {exitId, price, size}. closed: {exitPrice, realizedR}. note: {text}",
  })
  data!: Record<string, unknown>;
}

export class ScreenshotDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ format: "uuid" }) tradeId!: string;
  @ApiProperty({ enum: ["pending", "ready"] }) status!: "pending" | "ready";
  @ApiProperty({ type: String, nullable: true, description: "Short-lived presigned GET URL; null until the upload is confirmed" }) url!: string | null;
  @ApiProperty({ example: "image/png" }) contentType!: string;
  @ApiProperty() bytes!: number;
  @ApiProperty({ type: Number, nullable: true }) width!: number | null;
  @ApiProperty({ type: Number, nullable: true }) height!: number | null;
  @ApiProperty({ type: String, nullable: true, example: "M15" }) timeframeLabel!: string | null;
  @ApiProperty() position!: number;
  @ApiProperty() version!: number;
}

export class TradeDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty() version!: number;
  @ApiProperty({ format: "uuid" }) accountId!: string;
  @ApiProperty({ example: "IC Markets · Raw" }) accountName!: string;
  @ApiProperty({ example: "USD" }) accountCurrency!: string;
  @ApiProperty({ format: "uuid" }) instrumentId!: string;
  @ApiProperty({ example: "EURUSD" }) symbol!: string;
  @ApiProperty({ format: "uuid", nullable: true, type: String }) setupId!: string | null;
  @ApiProperty({ type: String, nullable: true, example: "London breakout" }) setupName!: string | null;
  @ApiProperty({ format: "uuid", nullable: true, type: String }) variantId!: string | null;
  @ApiProperty({ type: String, nullable: true, example: "B" }) variantKey!: string | null;
  @ApiProperty({ type: String, nullable: true, example: "Tight stop" }) variantName!: string | null;
  @ApiProperty({ enum: DIRECTIONS }) direction!: (typeof DIRECTIONS)[number];
  @ApiProperty({ enum: ["open", "closed"] }) status!: "open" | "closed";
  @ApiProperty() entryPrice!: string;
  @ApiProperty({ type: String, nullable: true, description: "null only on an imported trade that had no stop loss" }) stopPrice!: string | null;
  @ApiProperty({ type: String, nullable: true, description: "The first stop; R is measured against it. null: no stop, so no R" }) stopPriceInitial!: string | null;
  @ApiProperty({ type: String, nullable: true }) targetPrice!: string | null;
  @ApiProperty({ type: String, nullable: true, description: "Size-weighted average of the exits" }) exitPrice!: string | null;
  @ApiProperty() size!: string;
  @ApiProperty({ format: "date-time" }) openedAt!: string;
  @ApiProperty({ format: "date-time", nullable: true, type: String }) closedAt!: string | null;
  @ApiProperty({ format: "date", description: "The trading day opened on, in the user's time zone" }) tradingDay!: string;
  @ApiProperty({ enum: SESSIONS, nullable: true }) session!: (typeof SESSIONS)[number] | null;
  @ApiProperty() commission!: string;
  @ApiProperty() swapFunding!: string;
  @ApiProperty({ type: String, nullable: true }) leverage!: string | null;
  @ApiProperty({ enum: dataSource.enumValues, description: "manual, or where it was imported from" }) source!: (typeof dataSource.enumValues)[number];
  @ApiProperty({ type: String, nullable: true, description: "The broker's id of an imported trade" }) externalId!: string | null;
  @ApiProperty({ type: String, nullable: true, description: "The broker's own P&L on an imported trade; when set it is the net P&L" }) brokerPnl!: string | null;
  @ApiProperty({ type: String, nullable: true, description: "Quote → account currency, kept from when the trade was logged" }) fxRateUsed!: string | null;
  @ApiProperty({ enum: RISK_MODES, nullable: true }) riskMode!: (typeof RISK_MODES)[number] | null;
  @ApiProperty({ type: String, nullable: true }) riskValue!: string | null;
  @ApiProperty({ type: String, nullable: true, description: "Money at risk at the first stop, account currency" }) riskAmount!: string | null;
  @ApiProperty({ type: String, nullable: true }) plannedR!: string | null;
  @ApiProperty({ type: String, nullable: true }) realizedR!: string | null;
  @ApiProperty({ type: String, nullable: true, description: "Distance entry to the stop now, in pips" }) stopPips!: string | null;
  @ApiProperty({ type: String, nullable: true }) targetPips!: string | null;
  @ApiProperty({ type: String, nullable: true, description: "Result in pips at the average exit" }) resultPips!: string | null;
  @ApiProperty({ type: String, nullable: true }) grossPnl!: string | null;
  @ApiProperty({ type: String, nullable: true }) netPnl!: string | null;
  @ApiProperty({ enum: ["win", "loss", "breakeven"], nullable: true, description: "By realized R (by net P&L when the trade has no stop); null while open" }) result!: "win" | "loss" | "breakeven" | null;
  @ApiProperty({ enum: RULE_BREAK_KINDS, isArray: true, description: "Empty when no rule is broken" }) ruleBreaks!: (typeof RULE_BREAK_KINDS)[number][];
  @ApiProperty({ type: [TradeRuleCheckDto], description: "The trade's checklist: its variant's effective rules when logged" }) ruleChecks!: TradeRuleCheckDto[];
  @ApiProperty({ type: [TradeExitDto] }) exits!: TradeExitDto[];
  @ApiProperty({ type: [TradeTagDto] }) tags!: TradeTagDto[];
  @ApiProperty({ type: [ScreenshotDto], description: "By position" }) screenshots!: ScreenshotDto[];
  @ApiProperty({ type: [TradeEventDto], description: "Oldest first" }) events!: TradeEventDto[];
  @ApiProperty({ type: String, nullable: true }) notes!: string | null;
  @ApiProperty({ format: "date-time", nullable: true, type: String }) clientUpdatedAt!: string | null;
  @ApiProperty({ format: "date-time" }) createdAt!: string;
  @ApiProperty({ format: "date-time" }) updatedAt!: string;
  @ApiProperty({ format: "date-time", nullable: true, type: String, description: "Set when deleted" }) deletedAt!: string | null;
}

export class TradeSummaryDto {
  @ApiProperty({ description: "Trades matching, open and closed" }) trades!: number;
  @ApiProperty() closed!: number;
  @ApiProperty() wins!: number;
  @ApiProperty() losses!: number;
  @ApiProperty() breakeven!: number;
  @ApiProperty({ type: String, nullable: true, description: "Wins ÷ closed × 100, 1 decimal; null with none closed" }) winRate!: string | null;
  @ApiProperty({ type: String, nullable: true, description: "Average realized R of closed trades, 2 decimals" }) avgR!: string | null;
  @ApiProperty({ description: "Sum of realized R" }) netR!: string;
  @ApiProperty({ description: "Trades breaking a rule" }) ruleBroken!: number;
}

export class TradePageDto {
  @ApiProperty({ type: [TradeDto] }) items!: TradeDto[];
  @ApiProperty({ type: String, nullable: true, description: "Pass as `cursor` for the next page; null on the last page" }) nextCursor!: string | null;
  @ApiProperty({ type: TradeSummaryDto, description: "Over every trade the filters match, not just this page" }) summary!: TradeSummaryDto;
}
