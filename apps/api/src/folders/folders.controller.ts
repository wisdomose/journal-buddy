import { BadRequestException, Body, Controller, Delete, Get, Headers, HttpCode, Inject, NotFoundException, Param, Patch, Post, Query } from "@nestjs/common";
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiCreatedResponse,
  ApiNoContentResponse,
  ApiNotFoundResponse,
  ApiOkResponse,
  ApiProperty,
  ApiPropertyOptional,
  ApiTags,
  ApiUnauthorizedResponse,
} from "@nestjs/swagger";
import { Session, type UserSession } from "@thallesp/nestjs-better-auth";
import { Type } from "class-transformer";
import { ArrayMaxSize, IsArray, IsString, IsUUID, MaxLength, MinLength, ValidateNested } from "class-validator";
import { and, asc, eq, max, sql } from "drizzle-orm";
import { ApiIfMatch, ifMatchVersion, versionConflict } from "../common/concurrency.js";
import { afterKey, DEFAULT_PAGE_SIZE, decodeCursor, PageOf, PageQuery, pageOf } from "../common/pagination.js";
import { ProblemDto } from "../common/problem.dto.js";
import { userTransaction } from "../common/user-lock.js";
import { IsOptionalNotNull, UUID } from "../common/validation.js";
import { DATABASE, type Database, type Tx } from "../db/client.js";
import { folders, trades } from "../db/schema/index.js";
import { SettingsService } from "../settings/settings.service.js";
import { TradeFilterDto, tradeFilterSql } from "../trades/trade-filter.js";

type FolderRow = typeof folders.$inferSelect;

export class FolderDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ example: "London session" }) name!: string;
  @ApiProperty({ type: TradeFilterDto, description: "Which trades the folder shows (GET /trades?folderId=)" }) filter!: TradeFilterDto;
  @ApiProperty() position!: number;
  @ApiProperty({ description: "Trades it holds now" }) trades!: number;
  @ApiProperty() version!: number;
}

export class CreateFolderDto {
  @ApiProperty() @IsString() @MinLength(1) @MaxLength(80) name!: string;
  @ApiProperty({ type: TradeFilterDto }) @ValidateNested() @Type(() => TradeFilterDto) filter!: TradeFilterDto;
}

export class UpdateFolderDto {
  @ApiPropertyOptional() @IsOptionalNotNull() @IsString() @MinLength(1) @MaxLength(80) name?: string;
  @ApiPropertyOptional({ type: TradeFilterDto }) @IsOptionalNotNull() @ValidateNested() @Type(() => TradeFilterDto) filter?: TradeFilterDto;
}

export class ReorderFoldersDto {
  @ApiProperty({ type: [String], format: "uuid", description: "Every folder, in the new order" })
  @IsArray()
  @ArrayMaxSize(500)
  @IsUUID("all", { each: true })
  folderIds!: string[];
}

const FolderPage = PageOf(FolderDto);
const notFound = () => new NotFoundException({ code: "folder_not_found", detail: "No such folder" });

/** Only the filter's own fields are kept, without empty ones. */
function cleanFilter(f: TradeFilterDto): TradeFilterDto {
  return Object.fromEntries(Object.entries(f).filter(([, v]) => v !== undefined && v !== null && !(Array.isArray(v) && v.length === 0)));
}

/** Folders as the app shows them, with how many live trades each holds now (also read by GET /sync). */
export async function folderDtos(tx: Tx, userId: string, rows: FolderRow[], timeZone: string): Promise<FolderDto[]> {
  const out: FolderDto[] = [];
  for (const f of rows) {
    const [{ n }] = (await tx
      .select({ n: sql<number>`count(*)::int` })
      .from(trades)
      .where(and(...tradeFilterSql(userId, f.filter as TradeFilterDto, timeZone)))) as [{ n: number }];
    out.push({ id: f.id, name: f.name, filter: f.filter as TradeFilterDto, position: f.position, trades: n, version: f.version });
  }
  return out;
}

@ApiTags("folders")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("folders")
export class FoldersController {
  constructor(
    @Inject(DATABASE) private readonly db: Database,
    @Inject(SettingsService) private readonly settings: SettingsService,
  ) {}

  private async dtos(userId: string, rows: FolderRow[], tx: Tx = this.db): Promise<FolderDto[]> {
    return folderDtos(tx, userId, rows, await this.settings.timeZone(userId));
  }

  @Get()
  @ApiOkResponse({ type: FolderPage })
  async list(@Session() session: UserSession, @Query() query: PageQuery) {
    const userId = session.user.id;
    const limit = query.limit ?? DEFAULT_PAGE_SIZE;
    const cursor = decodeCursor(query.cursor, ["int", "uuid"]);
    const rows = await this.db
      .select()
      .from(folders)
      .where(
        and(
          eq(folders.userId, userId),
          cursor ? afterKey([sql`${folders.position}`, sql`${folders.id}`], [sql`${cursor[0]}::int`, sql`${cursor[1]}::uuid`], "asc") : undefined,
        ),
      )
      .orderBy(asc(folders.position), asc(folders.id))
      .limit(limit + 1);
    const page = pageOf(rows, limit, (r) => [r.position, r.id], (r) => r);
    return { items: await this.dtos(userId, page.items), nextCursor: page.nextCursor };
  }

  @Get(":id")
  @ApiOkResponse({ type: FolderDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  async get(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<FolderDto> {
    const [row] = await this.db.select().from(folders).where(and(eq(folders.id, id), eq(folders.userId, session.user.id)));
    if (!row) throw notFound();
    return (await this.dtos(session.user.id, [row]))[0]!;
  }

  @Post()
  @ApiCreatedResponse({ type: FolderDto })
  @ApiBadRequestResponse({ type: ProblemDto })
  async create(@Session() session: UserSession, @Body() body: CreateFolderDto): Promise<FolderDto> {
    const userId = session.user.id;
    const row = await userTransaction(this.db, userId, async (tx) => {
      const [last] = await tx.select({ max: max(folders.position) }).from(folders).where(eq(folders.userId, userId));
      const [row] = await tx
        .insert(folders)
        .values({ userId, name: body.name, filter: cleanFilter(body.filter), position: (last?.max ?? -1) + 1 })
        .returning();
      return row!;
    });
    return (await this.dtos(userId, [row]))[0]!;
  }

  @Patch(":id")
  @ApiOkResponse({ type: FolderDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(FolderDto)
  async update(
    @Session() session: UserSession,
    @Param("id", UUID) id: string,
    @Body() body: UpdateFolderDto,
    @Headers("if-match") ifMatchHeader: string | undefined,
  ): Promise<FolderDto> {
    const userId = session.user.id;
    const ifMatch = ifMatchVersion(ifMatchHeader);
    const updated = await userTransaction(this.db, userId, async (tx) => {
      const [row] = await tx.select().from(folders).where(and(eq(folders.id, id), eq(folders.userId, userId)));
      if (!row) throw notFound();
      if (ifMatch != null && ifMatch !== row.version) throw versionConflict((await this.dtos(userId, [row], tx))[0]);
      const [updated] = await tx
        .update(folders)
        .set({
          ...(body.name !== undefined ? { name: body.name } : {}),
          ...(body.filter !== undefined ? { filter: cleanFilter(body.filter) } : {}),
          version: sql`${folders.version} + 1`,
        })
        .where(eq(folders.id, id))
        .returning();
      return updated!;
    });
    return (await this.dtos(userId, [updated]))[0]!;
  }

  @Delete(":id")
  @HttpCode(204)
  @ApiNoContentResponse({ description: "Removed; its trades are untouched" })
  @ApiNotFoundResponse({ type: ProblemDto })
  async delete(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<void> {
    const userId = session.user.id;
    const [row] = await userTransaction(this.db, userId, (tx) => tx.delete(folders).where(and(eq(folders.id, id), eq(folders.userId, userId))).returning());
    if (!row) throw notFound();
  }

  @Post("reorder")
  @HttpCode(200)
  @ApiOkResponse({ type: [FolderDto] })
  @ApiBadRequestResponse({ type: ProblemDto })
  async reorder(@Session() session: UserSession, @Body() body: ReorderFoldersDto): Promise<FolderDto[]> {
    const userId = session.user.id;
    const rows = await userTransaction(this.db, userId, async (tx) => {
      const own = await tx.select().from(folders).where(eq(folders.userId, userId));
      const ids = new Set(own.map((f) => f.id));
      if (body.folderIds.length !== ids.size || new Set(body.folderIds).size !== ids.size || body.folderIds.some((f) => !ids.has(f))) {
        throw new BadRequestException({ code: "folder_ids_mismatch", detail: "List every folder once" });
      }
      for (const [position, id] of body.folderIds.entries()) {
        await tx.update(folders).set({ position, version: sql`${folders.version} + 1` }).where(and(eq(folders.id, id), sql`${folders.position} <> ${position}`));
      }
      return tx.select().from(folders).where(eq(folders.userId, userId)).orderBy(asc(folders.position));
    });
    return this.dtos(userId, rows);
  }
}
