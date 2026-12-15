import { Controller, Get, Inject } from "@nestjs/common";
import { ApiBearerAuth, ApiOkResponse, ApiProperty, ApiTags, ApiUnauthorizedResponse } from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { asc, eq, isNull, or, sql } from "drizzle-orm";
import { trimDecimal } from "../common/decimal-text.js";
import { DATABASE, type Database } from "../db/client.js";
import { assetClass, instruments } from "../db/schema/index.js";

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
}

@ApiTags("instruments")
@ApiBearerAuth()
@Controller("instruments")
export class InstrumentsController {
  constructor(@Inject(DATABASE) private readonly db: Database) {}

  /** The global instruments, with the user's own rows in place of global ones of the same symbol. */
  @Get()
  @ApiOkResponse({ type: [InstrumentDto] })
  @ApiUnauthorizedResponse({ description: "No session, or it has ended" })
  async list(@Session() session: UserSession): Promise<InstrumentDto[]> {
    const rows = await this.db
      .selectDistinctOn([instruments.symbol], {
        id: instruments.id,
        symbol: instruments.symbol,
        assetClass: instruments.assetClass,
        baseCcy: instruments.baseCcy,
        quoteCcy: instruments.quoteCcy,
        pipSize: instruments.pipSize,
        contractSize: instruments.contractSize,
        sizeStep: instruments.sizeStep,
        pricePrecision: instruments.pricePrecision,
        needsBrokerCheck: instruments.needsBrokerCheck,
        userId: instruments.userId,
      })
      .from(instruments)
      .where(or(isNull(instruments.userId), eq(instruments.userId, session.user.id)))
      // The user's row first within each symbol, so DISTINCT ON keeps it.
      .orderBy(asc(instruments.symbol), sql`${instruments.userId} is null`);
    return rows.map(({ userId, pipSize, contractSize, sizeStep, ...rest }) => ({
      ...rest,
      pipSize: trimDecimal(pipSize),
      contractSize: trimDecimal(contractSize),
      sizeStep: trimDecimal(sizeStep),
      scope: userId == null ? "global" : "user",
    }));
  }
}
