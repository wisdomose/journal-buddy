import { ApiProperty, ApiPropertyOptional } from "@nestjs/swagger";
import { Type } from "class-transformer";
import { IsBoolean, IsIn, IsInt, IsObject, IsOptional, IsString, IsUUID, Max, MaxLength, Min, registerDecorator, ValidateNested, type ValidationOptions } from "class-validator";
import { runStatus } from "../db/schema/index.js";
import { IsOptionalNotNull, isTimeZone } from "../common/validation.js";
import { DATE_FORMATS, type DateFormat, FILE_CLOCKS, IMPORT_PRESETS, type ImportPreset, isFileClock, SIZE_IN, type SizeIn } from "./presets.js";

/** An IANA zone or one of the named broker clocks (FILE_CLOCKS). */
function IsFileClock(options?: ValidationOptions) {
  return (object: object, propertyName: string) =>
    registerDecorator({
      name: "isFileClock",
      target: object.constructor,
      propertyName,
      options: { message: `${propertyName} must be an IANA time zone or ${FILE_CLOCKS.join(", ")}`, ...options },
      validator: { validate: (v: unknown) => typeof v === "string" && (isFileClock(v) || isTimeZone(v)) },
    });
}

/** CSV files up to 10 MB (a few tens of thousands of trades). */
export const MAX_IMPORT_BYTES = 10 * 1024 * 1024;
const RUN_STATUSES = runStatus.enumValues;

const column = (description: string) => ApiPropertyOptional({ type: String, ...(description ? { description } : {}) });

/** Field → header. "Price#2" is the second column called Price; "*" matches anything ("Net (*)", at most 3); "a|b" either header. */
export class ImportColumnsDto {
  @column("The broker's id for the trade; without one, a trade is known by its symbol, side, times, prices and size") @IsOptional() @IsString() @MaxLength(100) externalId?: string;
  @column("Required") @IsOptional() @IsString() @MaxLength(100) symbol?: string;
  @column("Required: buy/sell or long/short; other rows (deposits, balance) are skipped") @IsOptional() @IsString() @MaxLength(100) direction?: string;
  @column("Left out: the close time is used") @IsOptional() @IsString() @MaxLength(100) openedAt?: string;
  @column("Required; rows without one are still open and are skipped") @IsOptional() @IsString() @MaxLength(100) closedAt?: string;
  @column("Required") @IsOptional() @IsString() @MaxLength(100) entryPrice?: string;
  @column("Required") @IsOptional() @IsString() @MaxLength(100) exitPrice?: string;
  @column("Required, in lots or units") @IsOptional() @IsString() @MaxLength(100) size?: string;
  @column("The last stop; kept only while it is on the losing side of the entry") @IsOptional() @IsString() @MaxLength(100) stopPrice?: string;
  @column("") @IsOptional() @IsString() @MaxLength(100) targetPrice?: string;
  @column("") @IsOptional() @IsString() @MaxLength(100) commission?: string;
  @column("Swap or funding") @IsOptional() @IsString() @MaxLength(100) swap?: string;
  @column("Added to commission") @IsOptional() @IsString() @MaxLength(100) taxes?: string;
  @column("The broker's P&L; it is the trade's net P&L") @IsOptional() @IsString() @MaxLength(100) pnl?: string;
}

/** Changes to the preset's mapping; for a custom import, the whole mapping. Left out: the preset's. */
export class ImportMappingInput {
  @ApiPropertyOptional({ type: ImportColumnsDto }) @IsOptionalNotNull() @ValidateNested() @Type(() => ImportColumnsDto) columns?: ImportColumnsDto;
  @ApiPropertyOptional({
    example: "broker:new-york-close",
    description: "The clock the file's times are on: an IANA zone, or broker:new-york-close (New York + 7 h: UTC+2, UTC+3 in US summer time). Required for mt4 and mt5; default UTC otherwise",
  })
  @IsOptionalNotNull()
  @IsFileClock()
  timeZone?: string;
  @ApiPropertyOptional({ enum: DATE_FORMATS, description: "Time of day after the date, seconds optional" }) @IsOptionalNotNull() @IsIn(DATE_FORMATS) dateFormat?: DateFormat;
  @ApiPropertyOptional({ enum: ["opening", "closing"], description: "closing: the column says how it closed, so sell is long" })
  @IsOptionalNotNull()
  @IsIn(["opening", "closing"])
  directionOf?: "opening" | "closing";
  @ApiPropertyOptional({ enum: ["negative", "positive"], description: "How the file writes a paid commission or swap" })
  @IsOptionalNotNull()
  @IsIn(["negative", "positive"])
  feesPaidAre?: "negative" | "positive";
  @ApiPropertyOptional({ description: "The P&L column is already after commission and swap" }) @IsOptionalNotNull() @IsBoolean() pnlIncludesFees?: boolean;
  @ApiPropertyOptional({ description: "Commas are the decimal point. Left out: a semicolon file with numbers like 1,10 has them" }) @IsOptionalNotNull() @IsBoolean() decimalComma?: boolean;
  @ApiPropertyOptional({ enum: SIZE_IN, description: "What the size column counts; auto: a cell's own Lots or asset suffix, else units from 1,000 up on a contract of 1,000 or more" })
  @IsOptionalNotNull()
  @IsIn(SIZE_IN)
  sizeIn?: SizeIn;
  @ApiPropertyOptional({ type: "object", additionalProperties: { type: "string" }, example: { GER30: "GER40" }, description: "The file's symbol → the journal's" })
  @IsOptionalNotNull()
  @IsObject()
  symbols?: Record<string, string>;
}

export class ImportMappingDto {
  @ApiProperty({ type: ImportColumnsDto }) columns!: ImportColumnsDto;
  @ApiProperty({ type: String, nullable: true, description: "null: not given yet (mt4 and mt5 need one)" }) timeZone!: string | null;
  @ApiProperty({ enum: DATE_FORMATS }) dateFormat!: DateFormat;
  @ApiProperty({ enum: ["opening", "closing"] }) directionOf!: "opening" | "closing";
  @ApiProperty({ enum: ["negative", "positive"] }) feesPaidAre!: "negative" | "positive";
  @ApiProperty() pnlIncludesFees!: boolean;
  @ApiProperty({ type: Boolean, nullable: true, description: "null: worked out from the file" }) decimalComma!: boolean | null;
  @ApiProperty({ enum: SIZE_IN }) sizeIn!: SizeIn;
  @ApiProperty({ type: "object", additionalProperties: { type: "string" } }) symbols!: Record<string, string>;
}

export class CreateImportDto {
  @ApiProperty({ format: "uuid", description: "The account the trades go into" }) @IsUUID() accountId!: string;
  @ApiProperty({ enum: IMPORT_PRESETS }) @IsIn(IMPORT_PRESETS) preset!: ImportPreset;
  @ApiPropertyOptional({ type: ImportMappingInput }) @IsOptionalNotNull() @ValidateNested() @Type(() => ImportMappingInput) mapping?: ImportMappingInput;
  @ApiProperty({ minimum: 1, maximum: MAX_IMPORT_BYTES, description: "Exact file size; the upload must match it" })
  @IsInt()
  @Min(1)
  @Max(MAX_IMPORT_BYTES)
  bytes!: number;
  @ApiPropertyOptional({ type: String, nullable: true, example: "statement.csv" }) @IsOptional() @IsString() @MaxLength(200) fileName?: string | null;
}

export class ImportRowErrorDto {
  @ApiProperty({ description: "Line in the file" }) row!: number;
  @ApiProperty({ example: "unknown_instrument" }) code!: string;
  @ApiProperty() detail!: string;
}

export class ImportDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ format: "uuid" }) accountId!: string;
  @ApiProperty({ enum: IMPORT_PRESETS }) preset!: ImportPreset;
  @ApiProperty({ type: String, nullable: true }) fileName!: string | null;
  @ApiProperty() bytes!: number;
  @ApiProperty({ type: ImportMappingDto }) mapping!: ImportMappingDto;
  @ApiProperty({ enum: RUN_STATUSES, description: "pending until the job picks it up after start" }) status!: (typeof RUN_STATUSES)[number];
  @ApiProperty({ description: "Trade rows read (deposits and other lines not counted)" }) rows!: number;
  @ApiProperty() imported!: number;
  @ApiProperty({ description: "Already in the account (same broker id)" }) duplicates!: number;
  @ApiProperty({ description: "Rows that could not be imported; see errors" }) failed!: number;
  @ApiProperty({ type: [ImportRowErrorDto], description: "The first 500" }) errors!: ImportRowErrorDto[];
  @ApiProperty({ type: String, nullable: true, description: "Why the whole file failed" }) error!: string | null;
  @ApiProperty({ format: "uuid", type: String, nullable: true }) syncRunId!: string | null;
  @ApiProperty({ format: "date-time" }) createdAt!: string;
  @ApiProperty({ format: "date-time", type: String, nullable: true }) startedAt!: string | null;
  @ApiProperty({ format: "date-time", type: String, nullable: true }) finishedAt!: string | null;
  @ApiProperty({ format: "date-time", type: String, nullable: true, description: "Set once undone: its trades are deleted" }) undoneAt!: string | null;
}

export class ImportUploadDto {
  @ApiProperty({ type: ImportDto }) import!: ImportDto;
  @ApiProperty({ description: "PUT the file here with Content-Type text/csv and the Content-Length given, then POST start" }) uploadUrl!: string;
  @ApiProperty({ example: "text/csv" }) contentType!: string;
  @ApiProperty({ format: "date-time" }) expiresAt!: string;
}
