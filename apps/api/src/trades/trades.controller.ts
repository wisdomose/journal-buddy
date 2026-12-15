import { Body, Controller, Delete, Get, Headers, HttpCode, Inject, NotFoundException, Param, Put, Query, Res } from "@nestjs/common";
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiCreatedResponse,
  ApiNoContentResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiServiceUnavailableResponse,
  ApiTags,
  ApiUnauthorizedResponse,
} from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { and, desc, eq, sql } from "drizzle-orm";
import type { FastifyReply } from "fastify";
import { ApiETag, ApiIfMatch, ifMatchVersion } from "../common/concurrency.js";
import { DEFAULT_PAGE_SIZE, decodeCursor, encodeCursor, afterKey } from "../common/pagination.js";
import { ProblemDto } from "../common/problem.dto.js";
import { UUID } from "../common/validation.js";
import { DATABASE, type Database } from "../db/client.js";
import { folders, trades } from "../db/schema/index.js";
import { SettingsService } from "../settings/settings.service.js";
import { PutTradeDto, TradeDto, TradePageDto } from "./trade.dto.js";
import { filterOfQuery, type TradeFilterDto, tradeFilterSql, TradeListQuery } from "./trade-filter.js";
import { TradeReader } from "./trade-reader.js";
import { TradesService } from "./trades.service.js";

@ApiTags("trades")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("trades")
export class TradesController {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(TradesService) private readonly service: TradesService,
    @Inject(TradeReader) private readonly reader: TradeReader,
    @Inject(SettingsService) private readonly settings: SettingsService,
  ) {}

  /**
   * Creates or updates the trade with this client-generated id (UUIDv7). Creating needs no If-Match;
   * updating needs the version last read, else 409 with the server's copy. Sending the same
   * `clientUpdatedAt` again is a replay: 200 with the trade as it is, nothing changed.
   */
  @Put(":id")
  @ApiETag()
  @ApiOkResponse({ type: TradeDto, description: "Updated, or a replay" })
  @ApiCreatedResponse({ type: TradeDto, description: "Created" })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiNotFoundResponse({ type: ProblemDto, description: "The id belongs to someone else's trade" })
  @ApiServiceUnavailableResponse({ type: ProblemDto, description: "fx_rate_unavailable: no exchange rate for the trade date yet; retry later" })
  @ApiIfMatch(TradeDto)
  async put(
    @Session() session: UserSession,
    @Param("id", UUID) id: string,
    @Body() body: PutTradeDto,
    @Headers("if-match") ifMatch: string | undefined,
    @Res({ passthrough: true }) reply: FastifyReply,
  ): Promise<TradeDto> {
    const { created, trade } = await this.service.put(session.user.id, id, body, ifMatchVersion(ifMatch));
    void reply.status(created ? 201 : 200).header("etag", `"${trade.version}"`);
    return trade;
  }

  /** Live trades, newest opened first, with a summary over everything the filters match. */
  @Get()
  @ApiOkResponse({ type: TradePageDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  @ApiNotFoundResponse({ type: ProblemDto, description: "folderId is not one of the user's folders" })
  async list(@Session() session: UserSession, @Query() query: TradeListQuery): Promise<TradePageDto> {
    const userId = session.user.id;
    const timeZone = await this.settings.timeZone(userId);
    const where = tradeFilterSql(userId, filterOfQuery(query), timeZone);
    if (query.folderId) {
      const [folder] = await this.db.select().from(folders).where(and(eq(folders.id, query.folderId), eq(folders.userId, userId)));
      if (!folder) throw new NotFoundException({ code: "folder_not_found", detail: "No such folder" });
      where.push(...tradeFilterSql(userId, folder.filter as TradeFilterDto, timeZone));
    }
    const limit = query.limit ?? DEFAULT_PAGE_SIZE;
    const cursor = decodeCursor(query.cursor, ["timestamp", "uuid"]);
    const keyed = cursor
      ? [...where, afterKey([sql`${trades.openedAt}`, sql`${trades.id}`], [sql`${cursor[0]}::timestamptz`, sql`${cursor[1]}::uuid`], "desc")]
      : where;
    const rows = await this.db
      .select({ id: trades.id, openedAt: trades.openedAt })
      .from(trades)
      .where(and(...keyed))
      .orderBy(desc(trades.openedAt), desc(trades.id))
      .limit(limit + 1);
    const page = rows.slice(0, limit);
    const last = page[page.length - 1];
    return {
      items: await this.reader.load(userId, page.map((r) => r.id), timeZone),
      nextCursor: rows.length > limit && last ? encodeCursor([last.openedAt.toISOString(), last.id]) : null,
      summary: await this.reader.summary(where),
    };
  }

  @Get(":id")
  @ApiETag()
  @ApiOkResponse({ type: TradeDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  async get(@Session() session: UserSession, @Param("id", UUID) id: string, @Res({ passthrough: true }) reply: FastifyReply): Promise<TradeDto> {
    const userId = session.user.id;
    const trade = await this.reader.loadOne(userId, id, await this.settings.timeZone(userId));
    if (!trade || trade.deletedAt) throw new NotFoundException({ code: "trade_not_found", detail: "No such trade" });
    void reply.header("etag", `"${trade.version}"`);
    return trade;
  }

  /** Soft delete. */
  @Delete(":id")
  @HttpCode(204)
  @ApiNoContentResponse({ description: "Deleted" })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(TradeDto)
  async delete(@Session() session: UserSession, @Param("id", UUID) id: string, @Headers("if-match") ifMatch: string | undefined): Promise<void> {
    await this.service.delete(session.user.id, id, ifMatchVersion(ifMatch));
  }
}
