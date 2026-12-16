import { ApiProperty, ApiPropertyOptional } from "@nestjs/swagger";
import { Type } from "class-transformer";
import { ArrayMaxSize, IsArray, IsBoolean, IsOptional, IsString, IsUUID, MaxLength, MinLength, ValidateNested } from "class-validator";
import { DIRECTIONS, SESSIONS } from "../calc/index.js";
import { IsOptionalNotNull, IsPlainDate } from "../common/validation.js";
import { BreakdownGroupDto, MistakesDto, NullableAmountsDto, SummaryDto } from "../analytics/analytics.dto.js";
import { AmountsDto, UnitsDto } from "../analytics/journal-data.js";

/** Which sections the report holds. Left out: all of them. */
export class ReportIncludeDto {
  @ApiPropertyOptional({ default: true, description: "Breakdowns by session, setup and instrument" }) @IsOptionalNotNull() @IsBoolean() breakdowns?: boolean;
  @ApiPropertyOptional({ default: true, description: "Mistake tags, rule breaks and skipped rules" }) @IsOptionalNotNull() @IsBoolean() mistakes?: boolean;
  @ApiPropertyOptional({ default: true, description: "Each trading day's result" }) @IsOptionalNotNull() @IsBoolean() days?: boolean;
  @ApiPropertyOptional({ default: true, description: "The list of trades" }) @IsOptionalNotNull() @IsBoolean() trades?: boolean;
}

export class CreateReportDto {
  @ApiProperty({ example: "FTMO challenge · phase 1" }) @IsString() @MinLength(1) @MaxLength(120) name!: string;
  @ApiProperty({ format: "date", description: "First trading day, inclusive" }) @IsPlainDate() periodStart!: string;
  @ApiProperty({ format: "date", description: "Last trading day, inclusive" }) @IsPlainDate() periodEnd!: string;
  @ApiPropertyOptional({ type: [String], format: "uuid", description: "Empty or left out: every account" })
  @IsOptionalNotNull()
  @IsArray()
  @ArrayMaxSize(100)
  @IsUUID("all", { each: true })
  accountIds?: string[];
  @ApiPropertyOptional({ type: ReportIncludeDto }) @IsOptional() @ValidateNested() @Type(() => ReportIncludeDto) include?: ReportIncludeDto;
}

export class ReportAccountDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty() name!: string;
  @ApiProperty() currency!: string;
}

export class ReportDayDto {
  @ApiProperty({ format: "date" }) date!: string;
  @ApiProperty() trades!: number;
  @ApiProperty({ type: AmountsDto }) net!: AmountsDto;
}

export class ReportTradeDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ format: "date" }) day!: string;
  @ApiProperty() symbol!: string;
  @ApiProperty({ enum: DIRECTIONS }) direction!: (typeof DIRECTIONS)[number];
  @ApiProperty() accountName!: string;
  @ApiProperty({ type: String, nullable: true }) setupName!: string | null;
  @ApiProperty({ type: String, nullable: true }) variantKey!: string | null;
  @ApiProperty({ enum: SESSIONS, nullable: true }) session!: (typeof SESSIONS)[number] | null;
  @ApiProperty({ enum: ["open", "closed"] }) status!: "open" | "closed";
  @ApiProperty({ enum: ["win", "loss", "breakeven"], nullable: true }) result!: "win" | "loss" | "breakeven" | null;
  @ApiProperty({ type: NullableAmountsDto }) amounts!: NullableAmountsDto;
  @ApiProperty() ruleBroken!: boolean;
}

/** The report's numbers as they were when it was made; the phone lays them out and prints to PDF. */
export class ReportSnapshotDto {
  @ApiProperty({ format: "date-time" }) generatedAt!: string;
  @ApiProperty({ type: UnitsDto }) units!: UnitsDto;
  @ApiProperty({ type: [ReportAccountDto] }) accounts!: ReportAccountDto[];
  @ApiProperty({ type: SummaryDto, description: "Its equity curve thinned to 500 points at most" }) summary!: SummaryDto;
  @ApiProperty({ type: [BreakdownGroupDto] }) bySession!: BreakdownGroupDto[];
  @ApiProperty({ type: [BreakdownGroupDto] }) bySetup!: BreakdownGroupDto[];
  @ApiProperty({ type: [BreakdownGroupDto] }) byInstrument!: BreakdownGroupDto[];
  @ApiProperty({ type: MistakesDto, nullable: true }) mistakes!: MistakesDto | null;
  @ApiProperty({ type: [ReportDayDto], description: "Trading days with trades" }) days!: ReportDayDto[];
  @ApiProperty({ description: "Trades in the report (the CSV export has them all)" }) tradesTotal!: number;
  @ApiProperty({ type: [ReportTradeDto], description: "The latest 1,000 at most, oldest first" }) trades!: ReportTradeDto[];
}

export class ReportHeadlineDto {
  @ApiProperty({ description: "Closed trades" }) trades!: number;
  @ApiProperty({ type: String, nullable: true }) winRate!: string | null;
  @ApiProperty({ type: AmountsDto }) net!: AmountsDto;
}

export class ReportDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ example: "November 2026" }) name!: string;
  @ApiProperty({ format: "date" }) periodStart!: string;
  @ApiProperty({ format: "date" }) periodEnd!: string;
  @ApiProperty({ type: [String], format: "uuid", description: "Empty: every account" }) accountIds!: string[];
  @ApiProperty({ description: "Made by the monthly job" }) auto!: boolean;
  @ApiProperty({ type: ReportHeadlineDto }) headline!: ReportHeadlineDto;
  @ApiProperty({ format: "date-time" }) createdAt!: string;
  @ApiProperty() version!: number;
}

export class ReportDetailDto extends ReportDto {
  @ApiProperty({ type: ReportIncludeDto }) include!: Required<ReportIncludeDto>;
  @ApiProperty({ type: ReportSnapshotDto }) snapshot!: ReportSnapshotDto;
}
