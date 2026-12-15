import { ApiProperty, ApiPropertyOptional } from "@nestjs/swagger";
import { Type } from "class-transformer";
import {
  ArrayMaxSize,
  IsArray,
  IsBoolean,
  IsIn,
  IsInt,
  IsOptional,
  IsString,
  IsUUID,
  Max,
  MaxLength,
  Min,
  MinLength,
  ValidateIf,
  ValidateNested,
} from "class-validator";
import { RISK_MODES, RULE_CHANGE_ACTIONS, RULE_KINDS, SESSIONS } from "../calc/index.js";
import { IsDecimalString, IsOptionalNotNull } from "../common/validation.js";
import { variantStatus } from "../db/schema/index.js";

type RiskMode = (typeof RISK_MODES)[number];
type RuleKind = (typeof RULE_KINDS)[number];

// ── Responses ────────────────────────────────────────────────────────────────────────────────────

export class RuleDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ enum: RULE_KINDS, description: "entry: a rule to follow; skip: when to skip the trade" }) kind!: RuleKind;
  @ApiProperty({ example: "Wait for a 15m close outside the range" }) text!: string;
  @ApiProperty() position!: number;
  @ApiProperty() version!: number;
}

export class RuleChangeDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ format: "uuid", nullable: true, type: String, description: "The Base rule replaced or removed; null for an added rule" }) setupRuleId!: string | null;
  @ApiProperty({ enum: RULE_CHANGE_ACTIONS }) action!: (typeof RULE_CHANGE_ACTIONS)[number];
  @ApiProperty({ enum: RULE_KINDS, nullable: true }) kind!: RuleKind | null;
  @ApiProperty({ type: String, nullable: true }) text!: string | null;
  @ApiProperty({ type: Number, nullable: true }) position!: number | null;
}

export class EffectiveRuleDto {
  @ApiProperty({ format: "uuid", nullable: true, type: String, description: "Set for a Base rule as it is" }) setupRuleId!: string | null;
  @ApiProperty({ format: "uuid", nullable: true, type: String, description: "Set for a rule the variant added or replaced" }) variantRuleChangeId!: string | null;
  @ApiProperty({ enum: RULE_KINDS }) kind!: RuleKind;
  @ApiProperty() text!: string;
  @ApiProperty() position!: number;
}

export class LimitsDto {
  @ApiProperty({ enum: RISK_MODES }) riskMode!: RiskMode;
  @ApiProperty({ example: "0.5", description: "pct: percent of equity; amount: account currency" }) riskValue!: string;
  @ApiProperty({ type: String, nullable: true, example: "2", description: "Stop for the day at this many R lost" }) dailyLossStopR!: string | null;
  @ApiProperty({ type: Number, nullable: true }) maxTradesPerDay!: number | null;
  @ApiProperty({ type: Number, nullable: true }) cooloffMinutes!: number | null;
}

export class LimitOverridesDto {
  @ApiProperty({ enum: RISK_MODES, nullable: true, description: "null: the setup's" }) riskMode!: RiskMode | null;
  @ApiProperty({ type: String, nullable: true }) riskValue!: string | null;
  @ApiProperty({ type: String, nullable: true }) dailyLossStopR!: string | null;
  @ApiProperty({ type: Number, nullable: true }) maxTradesPerDay!: number | null;
  @ApiProperty({ type: Number, nullable: true }) cooloffMinutes!: number | null;
}

export class PlaybookStatsDto {
  @ApiProperty({ description: "Closed trades" }) trades!: number;
  @ApiProperty() openTrades!: number;
  @ApiProperty() wins!: number;
  @ApiProperty() losses!: number;
  @ApiProperty() breakeven!: number;
  @ApiProperty({ type: String, nullable: true, description: "Wins ÷ closed × 100, 1 decimal" }) winRate!: string | null;
  @ApiProperty({ type: String, nullable: true, description: "Average realized R, 2 decimals" }) avgR!: string | null;
  @ApiProperty({ description: "Sum of realized R" }) netR!: string;
  @ApiProperty({ type: String, nullable: true, description: "Closed trades breaking no rule ÷ closed × 100, 1 decimal" }) rulesFollowedPct!: string | null;
}

export class VariantDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ format: "uuid" }) setupId!: string;
  @ApiProperty({ example: "B" }) key!: string;
  @ApiProperty({ example: "Tight stop" }) name!: string;
  @ApiProperty({ format: "uuid", nullable: true, type: String }) parentVariantId!: string | null;
  @ApiProperty({ enum: variantStatus.enumValues }) status!: (typeof variantStatus.enumValues)[number];
  @ApiProperty({ description: "Sample-size goal while testing (\"6 of 20 trades\")" }) decideAfterTrades!: number;
  @ApiProperty({ type: LimitOverridesDto, description: "The variant's own limits; null fields use the setup's" }) overrides!: LimitOverridesDto;
  @ApiProperty({ type: LimitsDto, description: "The limits its trades are held to" }) limits!: LimitsDto;
  @ApiProperty({ type: [RuleChangeDto] }) ruleChanges!: RuleChangeDto[];
  @ApiProperty({ type: [EffectiveRuleDto], description: "The rules checklist for its trades: Base rules with its changes applied" }) effectiveRules!: EffectiveRuleDto[];
  @ApiProperty({ type: PlaybookStatsDto }) stats!: PlaybookStatsDto;
  @ApiProperty() version!: number;
}

export class SetupDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ example: "London breakout" }) name!: string;
  @ApiProperty({ type: String, nullable: true }) description!: string | null;
  @ApiProperty({ enum: SESSIONS, isArray: true }) sessions!: (typeof SESSIONS)[number][];
  @ApiProperty({ type: [String], format: "uuid" }) instrumentIds!: string[];
  @ApiProperty() archived!: boolean;
  @ApiProperty({ type: LimitsDto }) limits!: LimitsDto;
  @ApiProperty({ type: [RuleDto], description: "The Base rules, by position" }) rules!: RuleDto[];
  @ApiProperty({ type: [VariantDto], description: "By key" }) variants!: VariantDto[];
  @ApiProperty({ type: PlaybookStatsDto, description: "Every variant together" }) stats!: PlaybookStatsDto;
  @ApiProperty() version!: number;
}

export class DeleteOutcomeDto {
  @ApiProperty({ enum: ["deleted", "archived"], description: "archived: trades refer to it, so it is kept out of sight instead" }) outcome!: "deleted" | "archived";
}

// ── Requests ─────────────────────────────────────────────────────────────────────────────────────

export class NewRuleDto {
  @ApiProperty({ enum: RULE_KINDS }) @IsIn(RULE_KINDS) kind!: RuleKind;
  @ApiProperty() @IsString() @MinLength(1) @MaxLength(500) text!: string;
}

export class CreateRuleDto extends NewRuleDto {
  @ApiPropertyOptional({ minimum: 1, description: "Where to insert (1 first); the rest move down. Default: last" })
  @IsOptionalNotNull()
  @IsInt()
  @Min(1)
  @Max(1000)
  position?: number;
}

export class UpdateRuleDto {
  @ApiPropertyOptional({ enum: RULE_KINDS }) @IsOptionalNotNull() @IsIn(RULE_KINDS) kind?: RuleKind;
  @ApiPropertyOptional() @IsOptionalNotNull() @IsString() @MinLength(1) @MaxLength(500) text?: string;
}

export class ReorderRulesDto {
  @ApiProperty({ type: [String], format: "uuid", description: "Every Base rule of the setup, in the new order" })
  @IsArray()
  @ArrayMaxSize(200)
  @IsUUID("all", { each: true })
  ruleIds!: string[];
}

class LimitFields {
  @ApiPropertyOptional({ type: String, nullable: true, example: "2" }) @IsOptional() @IsDecimalString("r") dailyLossStopR?: string | null;
  @ApiPropertyOptional({ type: Number, nullable: true }) @IsOptional() @IsInt() @Min(1) @Max(1000) maxTradesPerDay?: number | null;
  @ApiPropertyOptional({ type: Number, nullable: true }) @IsOptional() @IsInt() @Min(1) @Max(100_000) cooloffMinutes?: number | null;
}

export class CreateSetupDto extends LimitFields {
  @ApiProperty() @IsString() @MinLength(1) @MaxLength(80) name!: string;
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(2000) description?: string | null;
  @ApiPropertyOptional({ enum: SESSIONS, isArray: true }) @IsOptionalNotNull() @IsArray() @IsIn(SESSIONS, { each: true }) sessions?: (typeof SESSIONS)[number][];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptionalNotNull() @IsArray() @ArrayMaxSize(100) @IsUUID("all", { each: true }) instrumentIds?: string[];
  @ApiProperty({ enum: RISK_MODES }) @IsIn(RISK_MODES) riskMode!: RiskMode;
  @ApiProperty({ example: "0.5" }) @IsDecimalString("riskValue") riskValue!: string;
  @ApiPropertyOptional({ type: [NewRuleDto], description: "Base rules, in order" })
  @IsOptionalNotNull()
  @IsArray()
  @ArrayMaxSize(100)
  @ValidateNested({ each: true })
  @Type(() => NewRuleDto)
  rules?: NewRuleDto[];
}

export class UpdateSetupDto extends LimitFields {
  @ApiPropertyOptional() @IsOptionalNotNull() @IsString() @MinLength(1) @MaxLength(80) name?: string;
  @ApiPropertyOptional({ type: String, nullable: true }) @IsOptional() @IsString() @MaxLength(2000) description?: string | null;
  @ApiPropertyOptional({ enum: SESSIONS, isArray: true }) @IsOptionalNotNull() @IsArray() @IsIn(SESSIONS, { each: true }) sessions?: (typeof SESSIONS)[number][];
  @ApiPropertyOptional({ type: [String], format: "uuid" }) @IsOptionalNotNull() @IsArray() @ArrayMaxSize(100) @IsUUID("all", { each: true }) instrumentIds?: string[];
  @ApiPropertyOptional({ enum: RISK_MODES }) @IsOptionalNotNull() @IsIn(RISK_MODES) riskMode?: RiskMode;
  @ApiPropertyOptional() @IsOptionalNotNull() @IsDecimalString("riskValue") riskValue?: string;
  @ApiPropertyOptional() @IsOptionalNotNull() @IsBoolean() archived?: boolean;
}

export class RuleChangeInput {
  @ApiPropertyOptional({ format: "uuid", description: "An existing change of this variant to keep (and update); omit for a new one" })
  @IsOptionalNotNull()
  @IsUUID()
  id?: string;
  @ApiProperty({ enum: RULE_CHANGE_ACTIONS }) @IsIn(RULE_CHANGE_ACTIONS) action!: (typeof RULE_CHANGE_ACTIONS)[number];
  @ApiPropertyOptional({ format: "uuid", nullable: true, type: String, description: "replace/remove: the Base rule. add: omitted" })
  @IsOptional()
  @IsUUID()
  setupRuleId?: string | null;
  @ApiPropertyOptional({ enum: RULE_KINDS, nullable: true, description: "add: required. replace: optional (keeps the Base rule's)" })
  @IsOptional()
  @IsIn(RULE_KINDS)
  kind?: RuleKind | null;
  @ApiPropertyOptional({ type: String, nullable: true, description: "add and replace: required" }) @IsOptional() @IsString() @MinLength(1) @MaxLength(500) text?: string | null;
  @ApiPropertyOptional({ type: Number, nullable: true, description: "add: required. replace: optional (keeps the Base rule's)" })
  @IsOptional()
  @IsInt()
  @Min(0)
  @Max(1000)
  position?: number | null;
}

class VariantFields extends LimitFields {
  @ApiPropertyOptional({ minimum: 1, maximum: 1000 }) @IsOptionalNotNull() @IsInt() @Min(1) @Max(1000) decideAfterTrades?: number;
  @ApiPropertyOptional({ enum: RISK_MODES, nullable: true, description: "With riskValue; both null use the setup's" })
  @IsOptional()
  @IsIn(RISK_MODES)
  riskMode?: RiskMode | null;
  @ApiPropertyOptional({ type: String, nullable: true }) @ValidateIf((o: VariantFields) => o.riskValue != null) @IsDecimalString("riskValue") riskValue?: string | null;
  @ApiPropertyOptional({ type: [RuleChangeInput], description: "The variant's changes to the Base rules: the full set" })
  @IsOptionalNotNull()
  @IsArray()
  @ArrayMaxSize(100)
  @ValidateNested({ each: true })
  @Type(() => RuleChangeInput)
  ruleChanges?: RuleChangeInput[];
}

export class CreateVariantDto extends VariantFields {
  @ApiProperty({ example: "Tight stop" }) @IsString() @MinLength(1) @MaxLength(80) name!: string;
  @ApiPropertyOptional({ format: "uuid", description: "Copy this variant's changes and overrides (default: the main variant); fields sent here win" })
  @IsOptionalNotNull()
  @IsUUID()
  parentVariantId?: string;
}

export class UpdateVariantDto extends VariantFields {
  @ApiPropertyOptional() @IsOptionalNotNull() @IsString() @MinLength(1) @MaxLength(80) name?: string;
  @ApiPropertyOptional({ enum: ["testing", "retired"], description: "The main variant changes only through promote" })
  @IsOptionalNotNull()
  @IsIn(["testing", "retired"])
  status?: "testing" | "retired";
}
