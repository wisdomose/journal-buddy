import { Body, Controller, Delete, Get, Header, HttpCode, Inject, NotFoundException, Param, Post, Query, Res } from "@nestjs/common";
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiCreatedResponse,
  ApiNoContentResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiProduces,
  ApiTags,
  ApiUnauthorizedResponse,
} from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { and, desc, eq, sql } from "drizzle-orm";
import type { FastifyReply } from "fastify";
import { afterKey, DEFAULT_PAGE_SIZE, decodeCursor, PageOf, PageQuery, pageOf } from "../common/pagination.js";
import { ProblemDto } from "../common/problem.dto.js";
import { userTransaction } from "../common/user-lock.js";
import { UUID } from "../common/validation.js";
import { DATABASE, type Database } from "../db/client.js";
import { reports } from "../db/schema/index.js";
import { CreateReportDto, ReportDetailDto, ReportDto } from "./reports.dto.js";
import { reportDetailDto, reportDto, ReportsService } from "./reports.service.js";

const ReportPage = PageOf(ReportDto);
const notFound = () => new NotFoundException({ code: "report_not_found", detail: "No such report" });

/** A file name from the report's name: letters, digits, spaces, dots and dashes. */
const fileName = (name: string) => `${name.replace(/[^\p{L}\p{N} ._-]+/gu, " ").replace(/\s+/g, " ").trim() || "report"}.csv`;

@ApiTags("reports")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("reports")
export class ReportsController {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(ReportsService) private readonly service: ReportsService,
  ) {}

  private async row(userId: string, id: string) {
    const [row] = await this.db.select().from(reports).where(and(eq(reports.id, id), eq(reports.userId, userId)));
    if (!row) throw notFound();
    return row;
  }

  /** Saved reports, latest period first. */
  @Get()
  @ApiOkResponse({ type: ReportPage })
  async list(@Session() session: UserSession, @Query() query: PageQuery) {
    const userId = session.user.id;
    const limit = query.limit ?? DEFAULT_PAGE_SIZE;
    const cursor = decodeCursor(query.cursor, ["date", "uuid"]);
    const rows = await this.db
      .select()
      .from(reports)
      .where(and(eq(reports.userId, userId), cursor ? afterKey([sql`${reports.periodStart}`, sql`${reports.id}`], [sql`${cursor[0]}::date`, sql`${cursor[1]}::uuid`], "desc") : undefined))
      .orderBy(desc(reports.periodStart), desc(reports.id))
      .limit(limit + 1);
    return pageOf(rows, limit, (r) => [r.periodStart, r.id], (page) => page.map(reportDto));
  }

  /** Makes a report of a period now: its numbers are kept as they are today. */
  @Post()
  @ApiCreatedResponse({ type: ReportDetailDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  async create(@Session() session: UserSession, @Body() body: CreateReportDto): Promise<ReportDetailDto> {
    return reportDetailDto(await this.service.create(session.user.id, body));
  }

  /** The report's numbers, for the report screen (printed to PDF on the phone). */
  @Get(":id")
  @ApiOkResponse({ type: ReportDetailDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  async get(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<ReportDetailDto> {
    return reportDetailDto(await this.row(session.user.id, id));
  }

  /** The report's trades as CSV (RFC 4180), every field, numbers as stored. */
  @Get(":id/export.csv")
  @ApiProduces("text/csv")
  @ApiOkResponse({ description: "text/csv; charset=utf-8, a header row then one row per trade", schema: { type: "string", format: "binary" } })
  @ApiNotFoundResponse({ type: ProblemDto })
  @Header("cache-control", "no-store")
  async csv(@Session() session: UserSession, @Param("id", UUID) id: string, @Res({ passthrough: true }) reply: FastifyReply): Promise<string> {
    const userId = session.user.id;
    const row = await this.row(userId, id);
    void reply
      .type("text/csv; charset=utf-8")
      .header("content-disposition", `attachment; filename="${fileName(row.name).replace(/"/g, "")}"; filename*=UTF-8''${encodeURIComponent(fileName(row.name))}`);
    return this.service.csv(userId, row);
  }

  @Delete(":id")
  @HttpCode(204)
  @ApiNoContentResponse({ description: "Deleted" })
  @ApiNotFoundResponse({ type: ProblemDto })
  async delete(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<void> {
    const userId = session.user.id;
    const [row] = await userTransaction(this.db, userId, (tx) => tx.delete(reports).where(and(eq(reports.id, id), eq(reports.userId, userId))).returning({ id: reports.id }));
    if (!row) throw notFound();
  }
}
