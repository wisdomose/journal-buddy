import { ApiProperty, ApiPropertyOptional } from "@nestjs/swagger";
import { Type } from "class-transformer";
import { IsIn, IsOptional } from "class-validator";
import { RULE_BREAK_KINDS } from "../calc/index.js";
import { AmountsDto, AnalyticsFilterQuery, UnitsDto } from "./journal-data.js";

export class NullableAmountsDto {
  @ApiProperty({ type: String, nullable: true }) r!: string | null;
  @ApiProperty({ type: String, nullable: true }) money!: string | null;
  @ApiProperty({ type: String, nullable: true }) pips!: string | null;
}

export class PeriodDto {
  @ApiProperty({ type: String, format: "date", nullable: true, description: "First trading day; null: from the first trade" }) from!: string | null;
  @ApiProperty({ type: String, format: "date", nullable: true, description: "Last trading day; null: up to now" }) to!: string | null;
}

export class StreakDto {
  @ApiProperty({ enum: ["win", "loss"] }) result!: "win" | "loss";
  @ApiProperty() length!: number;
}

export class StreaksDto {
  @ApiProperty({ description: "Most wins in a row" }) longestWin!: number;
  @ApiProperty({ description: "Most losses in a row" }) longestLoss!: number;
  @ApiProperty({ type: StreakDto, nullable: true, description: "The run the latest closed trade belongs to; null after a breakeven or with none" }) current!: StreakDto | null;
}

export class EquityPointDto {
  @ApiProperty({ format: "uuid", description: "The trade closed at this point" }) tradeId!: string;
  @ApiProperty({ format: "date-time" }) closedAt!: string;
  @ApiProperty({ format: "date", description: "Trading day closed on, user's time zone" }) day!: string;
  @ApiProperty({ type: AmountsDto, description: "Running total of every closed trade so far" }) total!: AmountsDto;
  @ApiProperty({ type: AmountsDto, description: "Running total of the trades that broke no rule: the result had every rule been followed" }) rulesFollowed!: AmountsDto;
}

export class RuleBreakCountDto {
  @ApiProperty({ enum: RULE_BREAK_KINDS }) kind!: (typeof RULE_BREAK_KINDS)[number];
  @ApiProperty({ description: "Trades breaking it" }) trades!: number;
}

export class SummaryDto {
  @ApiProperty({ type: UnitsDto }) units!: UnitsDto;
  @ApiProperty({ type: PeriodDto }) period!: PeriodDto;
  @ApiProperty({ description: "Closed trades" }) trades!: number;
  @ApiProperty({ description: "Trades still open" }) openTrades!: number;
  @ApiProperty() wins!: number;
  @ApiProperty() losses!: number;
  @ApiProperty() breakeven!: number;
  @ApiProperty({ type: String, nullable: true, example: "54.0", description: "Wins ÷ closed × 100, 1 decimal" }) winRate!: string | null;
  @ApiProperty({ type: String, nullable: true, example: "0.31", description: "Average realized R (trades with a stop)" }) avgR!: string | null;
  @ApiProperty({ type: String, nullable: true }) avgWinR!: string | null;
  @ApiProperty({ type: String, nullable: true }) avgLossR!: string | null;
  @ApiProperty({ type: String, nullable: true, example: "2.80", description: "Σ R of wins ÷ |Σ R of losses|; null with no losses" }) profitFactor!: string | null;
  @ApiProperty({ type: NullableAmountsDto, description: "Average result per closed trade (in R, the same as avgR)" }) expectancy!: NullableAmountsDto;
  @ApiProperty({ type: AmountsDto }) net!: AmountsDto;
  @ApiProperty({ type: AmountsDto, description: "Net of the trades that broke no rule" }) ifRulesFollowed!: AmountsDto;
  @ApiProperty({ description: "Trades (open or closed) breaking at least one rule" }) ruleBroken!: number;
  @ApiProperty({ type: [RuleBreakCountDto] }) ruleBreaks!: RuleBreakCountDto[];
  @ApiProperty({ example: "-2.00", description: "Worst dip of the running R, closing order (0 or negative)" }) worstDipR!: string;
  @ApiProperty({ type: StreaksDto }) streaks!: StreaksDto;
  @ApiProperty({ type: [EquityPointDto], description: "One point per closed trade, closing order" }) equityCurve!: EquityPointDto[];
}

export const BREAKDOWNS = ["session", "setup", "variant", "instrument", "weekday", "hour", "direction"] as const;
export type Breakdown = (typeof BREAKDOWNS)[number];

export class BreakdownQuery extends AnalyticsFilterQuery {
  @ApiProperty({ enum: BREAKDOWNS }) @IsIn(BREAKDOWNS) by!: Breakdown;
}

export class GroupStatsDto {
  @ApiProperty({ description: "Closed trades" }) trades!: number;
  @ApiProperty() wins!: number;
  @ApiProperty() losses!: number;
  @ApiProperty() breakeven!: number;
  @ApiProperty({ type: String, nullable: true }) winRate!: string | null;
  @ApiProperty({ type: String, nullable: true }) avgR!: string | null;
  @ApiProperty({ type: String, nullable: true }) profitFactor!: string | null;
  @ApiProperty({ type: AmountsDto }) net!: AmountsDto;
}

export class BreakdownGroupDto extends GroupStatsDto {
  @ApiProperty({
    description:
      "session: asia, london, overlap, new_york or none; setup, variant, instrument: the id; weekday: 1 (Monday) to 7; hour: 0 to 23 (user's time zone, opening time); direction: long or short",
  })
  key!: string;
  @ApiProperty({ type: String, nullable: true, description: "Setup name, variant name or symbol; null for the other groupings" }) name!: string | null;
  @ApiProperty({ type: String, nullable: true, description: "variant: its setup's name" }) setupName!: string | null;
  @ApiProperty({ type: String, nullable: true, description: "variant: its key (A, B…)" }) variantKey!: string | null;
}

export class BreakdownDto {
  @ApiProperty({ type: UnitsDto }) units!: UnitsDto;
  @ApiProperty({ enum: BREAKDOWNS }) by!: Breakdown;
  @ApiProperty({
    type: [BreakdownGroupDto],
    description: "session: the four sessions, then none if any trade had none; weekday: all 7; hour: all 24; direction: both; setup, variant, instrument: those with trades, most net R first",
  })
  groups!: BreakdownGroupDto[];
}

export const BIN_WIDTHS = ["0.25", "0.5", "1"] as const;

export class DistributionQuery extends AnalyticsFilterQuery {
  @ApiPropertyOptional({ enum: BIN_WIDTHS, default: "1", description: "Width of each bin in R" }) @IsOptional() @Type(() => String) @IsIn(BIN_WIDTHS) width?: (typeof BIN_WIDTHS)[number];
}

export class BinDto {
  @ApiProperty({ example: "-1", description: "The bin's middle: trades whose R rounds (half-even) to this multiple of the width" }) r!: string;
  @ApiProperty() trades!: number;
}

export class DistributionDto {
  @ApiProperty({ example: "1" }) width!: string;
  @ApiProperty({ description: "Closed trades with R" }) trades!: number;
  @ApiProperty({ description: "Closed trades with no R (no stop), not in the bins" }) withoutR!: number;
  @ApiProperty({ type: [BinDto], description: "Every bin from the lowest to the highest, empty ones included" }) bins!: BinDto[];
}

export class MistakeTagDto {
  @ApiProperty({ format: "uuid" }) tagId!: string;
  @ApiProperty({ example: "Moved stop" }) name!: string;
  @ApiProperty({ description: "Closed trades with the tag" }) trades!: number;
  @ApiProperty({ type: AmountsDto, description: "Their total result: what the mistake cost (negative) or made" }) net!: AmountsDto;
}

export class RuleBreakCostDto {
  @ApiProperty({ enum: RULE_BREAK_KINDS }) kind!: (typeof RULE_BREAK_KINDS)[number];
  @ApiProperty() trades!: number;
  @ApiProperty({ type: AmountsDto }) net!: AmountsDto;
}

export class SkippedRuleDto {
  @ApiProperty({ format: "uuid" }) setupId!: string;
  @ApiProperty() setupName!: string;
  @ApiProperty({ enum: ["entry", "skip"] }) kind!: "entry" | "skip";
  @ApiProperty({ description: "The rule's wording on the trades' checklists" }) text!: string;
  @ApiProperty({ description: "Closed trades where it wasn't followed" }) trades!: number;
  @ApiProperty({ type: AmountsDto }) net!: AmountsDto;
}

export class MistakesDto {
  @ApiProperty({ type: UnitsDto }) units!: UnitsDto;
  @ApiProperty({ type: [MistakeTagDto], description: "Mistake tags on closed trades, costliest (lowest R) first" }) tags!: MistakeTagDto[];
  @ApiProperty({ type: [RuleBreakCostDto], description: "Each kind of rule break on closed trades, costliest first" }) ruleBreaks!: RuleBreakCostDto[];
  @ApiProperty({ type: [SkippedRuleDto], description: "Checklist rules not followed on closed trades, costliest first" }) skippedRules!: SkippedRuleDto[];
}

