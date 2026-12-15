import { BadRequestException, Body, ConflictException, Controller, Get, Headers, Inject, NotFoundException, Param, Patch, Post } from "@nestjs/common";
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiConflictResponse,
  ApiCreatedResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiProperty,
  ApiPropertyOptional,
  ApiTags,
  ApiUnauthorizedResponse,
} from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { IsIn, IsInt, Matches, Max, Min, ValidateIf } from "class-validator";
import { and, asc, eq, isNull, or, sql } from "drizzle-orm";
import { dec } from "../calc/index.js";
import { ApiIfMatch, ifMatchVersion, versionConflict } from "../common/concurrency.js";
import { trimDecimal } from "../common/decimal-text.js";
import { isUniqueViolation } from "../common/pg-errors.js";
import { userTransaction } from "../common/user-lock.js";
import { ProblemDto } from "../common/problem.dto.js";
import { IsDecimalString, IsOptionalNotNull, UUID } from "../common/validation.js";
import { DATABASE, type Database } from "../db/client.js";
import { assetClass, instruments } from "../db/schema/index.js";

type InstrumentRow = typeof instruments.$inferSelect;
const CCY = /^[A-Z]{3,5}$/;

export class InstrumentDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ example: "EURUSD" }) symbol!: string;
  @ApiProperty({ enum: assetClass.enumValues }) assetClass!: (typeof assetClass.enumValues)[number];
  @ApiProperty({ type: String, nullable: true, example: "EUR", description: "null for indices" }) baseCcy!: string | null;
  @ApiProperty({ example: "USD" }) quoteCcy!: string;
  @ApiProperty({ example: "0.0001", description: "Decimal string" }) pipSize!: string;
  @ApiProperty({ example: "100000", description: "Decimal string" }) contractSize!: string;
  @ApiProperty({ example: "0.01", description: "Decimal string; sizes round down to it" }) sizeStep!: string;
  @ApiProperty({ example: 5 }) pricePrecision!: number;
  @ApiProperty({ description: "Seed values not yet checked against the broker" }) needsBrokerCheck!: boolean;
  @ApiProperty({ enum: ["global", "user"], description: "user: the user's own row, shadowing any global row with that symbol" })
  scope!: "global" | "user";
  @ApiProperty() version!: number;
}

/** A user's own instrument: their broker's specs for a symbol, shadowing the global row of that symbol. */
export class CreateInstrumentDto {
  @ApiProperty({ example: "EURUSD" }) @Matches(/^[A-Z0-9._-]{1,20}$/, { message: "symbol must be 1–20 capitals, digits, . _ or -" }) symbol!: string;
  @ApiProperty({ enum: assetClass.enumValues }) @IsIn(assetClass.enumValues) assetClass!: (typeof assetClass.enumValues)[number];
  @ApiPropertyOptional({ type: String, nullable: true, description: "null for indices" })
  @ValidateIf((o: CreateInstrumentDto) => o.baseCcy != null)
  @Matches(CCY)
  baseCcy?: string | null;
  @ApiProperty({ example: "USD" }) @Matches(CCY) quoteCcy!: string;
  @ApiProperty({ example: "0.0001" }) @IsDecimalString("price") pipSize!: string;
  @ApiProperty({ example: "100000" }) @IsDecimalString("quantity") contractSize!: string;
  @ApiProperty({ example: "0.01" }) @IsDecimalString("quantity") sizeStep!: string;
  @ApiProperty({ example: 5, minimum: 0, maximum: 10 }) @IsInt() @Min(0) @Max(10) pricePrecision!: number;
}

/** Any of the fields; only baseCcy may be null. */
export class UpdateInstrumentDto {
  @ApiPropertyOptional({ example: "EURUSD" }) @IsOptionalNotNull() @Matches(/^[A-Z0-9._-]{1,20}$/, { message: "symbol must be 1–20 capitals, digits, . _ or -" }) symbol?: string;
  @ApiPropertyOptional({ enum: assetClass.enumValues }) @IsOptionalNotNull() @IsIn(assetClass.enumValues) assetClass?: (typeof assetClass.enumValues)[number];
  @ApiPropertyOptional({ type: String, nullable: true, description: "null for indices" })
  @ValidateIf((o: UpdateInstrumentDto) => o.baseCcy != null)
  @Matches(CCY)
  baseCcy?: string | null;
  @ApiPropertyOptional({ example: "USD" }) @IsOptionalNotNull() @Matches(CCY) quoteCcy?: string;
  @ApiPropertyOptional({ example: "0.0001" }) @IsOptionalNotNull() @IsDecimalString("price") pipSize?: string;
  @ApiPropertyOptional({ example: "100000" }) @IsOptionalNotNull() @IsDecimalString("quantity") contractSize?: string;
  @ApiPropertyOptional({ example: "0.01" }) @IsOptionalNotNull() @IsDecimalString("quantity") sizeStep?: string;
  @ApiPropertyOptional({ example: 5, minimum: 0, maximum: 10 }) @IsOptionalNotNull() @IsInt() @Min(0) @Max(10) pricePrecision?: number;
}

/** The instrument fields a request may set, picked by name (a DTO is never spread into a write). */
function instrumentFields(body: UpdateInstrumentDto) {
  const fields = {
    symbol: body.symbol,
    assetClass: body.assetClass,
    baseCcy: body.baseCcy,
    quoteCcy: body.quoteCcy,
    pipSize: body.pipSize,
    contractSize: body.contractSize,
    sizeStep: body.sizeStep,
    pricePrecision: body.pricePrecision,
  };
  return Object.fromEntries(Object.entries(fields).filter(([, v]) => v !== undefined)) as Partial<typeof fields>;
}

/** Global rows and the user's own; a user row is listed in place of the global row of its symbol. */
export function instrumentDto(row: InstrumentRow): InstrumentDto {
  return {
    id: row.id,
    symbol: row.symbol,
    assetClass: row.assetClass,
    baseCcy: row.baseCcy,
    quoteCcy: row.quoteCcy,
    pipSize: trimDecimal(row.pipSize),
    contractSize: trimDecimal(row.contractSize),
    sizeStep: trimDecimal(row.sizeStep),
    pricePrecision: row.pricePrecision,
    needsBrokerCheck: row.needsBrokerCheck,
    scope: row.userId == null ? "global" : "user",
    version: row.version,
  };
}

function checkSpecs(body: Partial<CreateInstrumentDto>) {
  for (const field of ["pipSize", "contractSize", "sizeStep"] as const) {
    const value = body[field];
    if (value != null && dec(value).lte(0)) {
      throw new BadRequestException({ code: "bad_spec", detail: `${field} must be above 0` });
    }
  }
}

@ApiTags("instruments")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("instruments")
export class InstrumentsController {
  constructor(@Inject(DATABASE) private readonly db: Database) {}

  /** The global instruments, with the user's own rows in place of global ones of the same symbol. */
  @Get()
  @ApiOkResponse({ type: [InstrumentDto] })
  @ApiUnauthorizedResponse({ description: "No session, or it has ended" })
  async list(@Session() session: UserSession): Promise<InstrumentDto[]> {
    const rows = await this.db
      .selectDistinctOn([instruments.symbol])
      .from(instruments)
      .where(or(isNull(instruments.userId), eq(instruments.userId, session.user.id)))
      // The user's row first within each symbol, so DISTINCT ON keeps it.
      .orderBy(asc(instruments.symbol), sql`${instruments.userId} is null`);
    return rows.map(instrumentDto);
  }

  /** Adds the user's own instrument; with a global symbol, it shadows the global row for this user. */
  @Post()
  @ApiCreatedResponse({ type: InstrumentDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiConflictResponse({ type: ProblemDto, description: "instrument_exists: the user already has this symbol" })
  async create(@Session() session: UserSession, @Body() body: CreateInstrumentDto): Promise<InstrumentDto> {
    checkSpecs(body);
    const userId = session.user.id;
    const [row] = await userTransaction(this.db, userId, (tx) =>
      tx
        .insert(instruments)
        .values({ symbol: body.symbol, assetClass: body.assetClass, quoteCcy: body.quoteCcy, pipSize: body.pipSize, contractSize: body.contractSize, sizeStep: body.sizeStep, pricePrecision: body.pricePrecision, baseCcy: body.baseCcy ?? null, userId, needsBrokerCheck: false })
        .onConflictDoNothing()
        .returning(),
    );
    if (!row) throw new ConflictException({ code: "instrument_exists", detail: "You already have this symbol" });
    return instrumentDto(row);
  }

  /**
   * Edits the user's own instrument. Editing a global one creates the user's own copy with the
   * changes (a new id, shadowing the global row); trades already logged keep the specs they were
   * logged with (their own copy, PLAN.md §6).
   */
  @Patch(":id")
  @ApiOkResponse({ type: InstrumentDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(InstrumentDto)
  async update(
    @Session() session: UserSession,
    @Param("id", UUID) id: string,
    @Body() body: UpdateInstrumentDto,
    @Headers("if-match") ifMatchHeader: string | undefined,
  ): Promise<InstrumentDto> {
    checkSpecs(body);
    const userId = session.user.id;
    const ifMatch = ifMatchVersion(ifMatchHeader);
    const changes = instrumentFields(body);
    const row = await userTransaction(this.db, userId, async (tx) => {
      const [row] = await tx
        .select()
        .from(instruments)
        .where(and(eq(instruments.id, id), or(isNull(instruments.userId), eq(instruments.userId, userId))));
      if (!row) throw new NotFoundException({ code: "instrument_not_found", detail: "No such instrument" });
      if (ifMatch != null && ifMatch !== row.version) throw versionConflict(instrumentDto(row));
      if (row.userId == null) {
        const global = {
          symbol: row.symbol,
          assetClass: row.assetClass,
          baseCcy: row.baseCcy,
          quoteCcy: row.quoteCcy,
          pipSize: row.pipSize,
          contractSize: row.contractSize,
          sizeStep: row.sizeStep,
          pricePrecision: row.pricePrecision,
        };
        const [own] = await tx
          .insert(instruments)
          .values({ ...global, ...changes, userId, needsBrokerCheck: false })
          .onConflictDoNothing()
          .returning();
        if (!own) throw new ConflictException({ code: "instrument_exists", detail: "You already have this symbol" });
        return own;
      }
      try {
        const [updated] = await tx
          .update(instruments)
          .set({ ...changes, needsBrokerCheck: false, version: sql`${instruments.version} + 1` })
          .where(eq(instruments.id, id))
          .returning();
        return updated!;
      } catch (error) {
        if (isUniqueViolation(error)) throw new ConflictException({ code: "instrument_exists", detail: "You already have this symbol" });
        throw error;
      }
    });
    return instrumentDto(row);
  }
}
