import { BadRequestException, Controller, Get, Inject, Query } from "@nestjs/common";
import { ApiBadRequestResponse, ApiBearerAuth, ApiOkResponse, ApiProperty, ApiPropertyOptional, ApiTags, ApiUnauthorizedResponse } from "@nestjs/swagger";
import { IsISO8601, IsOptional, Matches } from "class-validator";
import { asc, between } from "drizzle-orm";
import { Temporal } from "temporal-polyfill";
import { trimDecimal } from "../common/decimal-text.js";
import { DATABASE, type Database } from "../db/client.js";
import { fxRates } from "../db/schema/index.js";

/** Days returned when only `to` is given: enough for the app to find the date a pair resolves on. */
export const FX_RATES_DEFAULT_DAYS = 7;
/** The longest range one request may ask for. */
export const FX_RATES_MAX_DAYS = 31;

const YMD = /^\d{4}-\d{2}-\d{2}$/;

export class FxRatesQuery {
  @ApiPropertyOptional({ format: "date", description: `First date (YYYY-MM-DD), inclusive. Defaults to ${FX_RATES_DEFAULT_DAYS - 1} days before \`to\`.` })
  @IsOptional()
  @IsISO8601({ strict: true })
  @Matches(YMD, { message: "from must be YYYY-MM-DD" })
  from?: string;

  @ApiPropertyOptional({ format: "date", description: "Last date (YYYY-MM-DD), inclusive. Defaults to today (UTC)." })
  @IsOptional()
  @IsISO8601({ strict: true })
  @Matches(YMD, { message: "to must be YYYY-MM-DD" })
  to?: string;
}

export class FxRateDto {
  @ApiProperty({ format: "date", description: "The date of this stored rate" }) date!: string;
  @ApiProperty({ example: "EUR" }) base!: string;
  @ApiProperty({ example: "USD" }) quote!: string;
  @ApiProperty({ example: "1.0850", description: "1 base = rate quote, as a decimal string" }) rate!: string;
}

export class FxRatesDto {
  @ApiProperty({ format: "date" }) from!: string;
  @ApiProperty({ format: "date" }) to!: string;
  @ApiProperty({ type: [FxRateDto], description: "Every stored row dated from `from` to `to`, by date, base, quote" }) rates!: FxRateDto[];
}

@ApiTags("fx-rates")
@ApiBearerAuth()
@Controller("fx-rates")
export class FxRatesController {
  constructor(@Inject(DATABASE) private readonly db: Database) {}

  /**
   * Every stored rate row dated `from` to `to`, not just each pair's latest: the app caches them and
   * picks a trade's rate with the same selection as the server (calc/fx.ts chooseRate: the latest
   * date on or before the trade date where the pair resolves, every leg of a cross from that one
   * date). Over a range ending on or after the trade date and starting 6 or more days before it,
   * that gives the server's rate (the daily job stores every day, weekends included).
   */
  @Get()
  @ApiOkResponse({ type: FxRatesDto })
  @ApiBadRequestResponse({ description: `A date isn't YYYY-MM-DD, \`from\` is after \`to\`, or the range is over ${FX_RATES_MAX_DAYS} days` })
  @ApiUnauthorizedResponse({ description: "No session, or it has ended" })
  async list(@Query() query: FxRatesQuery): Promise<FxRatesDto> {
    const to = Temporal.PlainDate.from(query.to ?? Temporal.Now.plainDateISO("UTC").toString());
    const from = query.from ? Temporal.PlainDate.from(query.from) : to.subtract({ days: FX_RATES_DEFAULT_DAYS - 1 });
    if (Temporal.PlainDate.compare(from, to) > 0) throw new BadRequestException("from is after to");
    if (from.until(to).days + 1 > FX_RATES_MAX_DAYS) throw new BadRequestException(`At most ${FX_RATES_MAX_DAYS} days`);

    const rows = await this.db
      .select({ date: fxRates.date, base: fxRates.base, quote: fxRates.quote, rate: fxRates.rate })
      .from(fxRates)
      .where(between(fxRates.date, from.toString(), to.toString()))
      .orderBy(asc(fxRates.date), asc(fxRates.base), asc(fxRates.quote));
    return { from: from.toString(), to: to.toString(), rates: rows.map((r) => ({ ...r, rate: trimDecimal(r.rate) })) };
  }
}
