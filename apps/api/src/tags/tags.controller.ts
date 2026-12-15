import { BadRequestException, Body, ConflictException, Controller, Delete, Get, Headers, HttpCode, Inject, NotFoundException, Param, Patch, Post, Query } from "@nestjs/common";
import {
  ApiBadRequestResponse,
  ApiBearerAuth,
  ApiConflictResponse,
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
import { ArrayMaxSize, IsArray, IsIn, IsOptional, IsString, IsUUID, MaxLength, MinLength } from "class-validator";
import { and, asc, eq, max, sql } from "drizzle-orm";
import { ApiIfMatch, ifMatchVersion, versionConflict } from "../common/concurrency.js";
import { afterKey, DEFAULT_PAGE_SIZE, decodeCursor, PageOf, PageQuery, pageOf } from "../common/pagination.js";
import { isUniqueViolation } from "../common/pg-errors.js";
import { ProblemDto } from "../common/problem.dto.js";
import { userTransaction } from "../common/user-lock.js";
import { IsOptionalNotNull, UUID } from "../common/validation.js";
import { DATABASE, type Database } from "../db/client.js";
import { tagKind, tags } from "../db/schema/index.js";

type TagKind = (typeof tagKind.enumValues)[number];
type TagRow = typeof tags.$inferSelect;

export class TagDto {
  @ApiProperty({ format: "uuid" }) id!: string;
  @ApiProperty({ enum: tagKind.enumValues, description: "mood: state of mind; mistake: what went wrong" }) kind!: TagKind;
  @ApiProperty({ example: "FOMO" }) name!: string;
  @ApiProperty({ description: "Order within its kind, 0 first" }) position!: number;
  @ApiProperty() version!: number;
}

export class CreateTagDto {
  @ApiProperty({ enum: tagKind.enumValues }) @IsIn(tagKind.enumValues) kind!: TagKind;
  @ApiProperty() @IsString() @MinLength(1) @MaxLength(40) name!: string;
}

export class UpdateTagDto {
  @ApiPropertyOptional() @IsOptionalNotNull() @IsString() @MinLength(1) @MaxLength(40) name?: string;
}

export class ReorderTagsDto {
  @ApiProperty({ enum: tagKind.enumValues }) @IsIn(tagKind.enumValues) kind!: TagKind;
  @ApiProperty({ type: [String], format: "uuid", description: "Every tag of that kind, in the new order" })
  @IsArray()
  @ArrayMaxSize(500)
  @IsUUID("all", { each: true })
  tagIds!: string[];
}

export class TagListQuery extends PageQuery {
  @ApiPropertyOptional({ enum: tagKind.enumValues }) @IsOptional() @IsIn(tagKind.enumValues) kind?: TagKind;
}

const TagPage = PageOf(TagDto);
export const tagDto = (t: TagRow): TagDto => ({ id: t.id, kind: t.kind, name: t.name, position: t.position, version: t.version });
const notFound = () => new NotFoundException({ code: "tag_not_found", detail: "No such tag" });
const duplicate = () => new ConflictException({ code: "tag_exists", detail: "Tag already exists" });

@ApiTags("tags")
@ApiBearerAuth()
@ApiUnauthorizedResponse({ type: ProblemDto, description: "No session, or it has ended" })
@Controller("tags")
export class TagsController {
  constructor(@Inject(DATABASE) private readonly db: Database) {}

  /** Mood and mistake tags, by kind then position. */
  @Get()
  @ApiOkResponse({ type: TagPage })
  async list(@Session() session: UserSession, @Query() query: TagListQuery) {
    const limit = query.limit ?? DEFAULT_PAGE_SIZE;
    const cursor = decodeCursor(query.cursor, [tagKind.enumValues, "int", "uuid"]);
    const rows = await this.db
      .select()
      .from(tags)
      .where(
        and(
          eq(tags.userId, session.user.id),
          query.kind ? eq(tags.kind, query.kind) : undefined,
          cursor
            ? afterKey(
                [sql`${tags.kind}`, sql`${tags.position}`, sql`${tags.id}`],
                [sql`${cursor[0]}::journal.tag_kind`, sql`${cursor[1]}::int`, sql`${cursor[2]}::uuid`],
                "asc",
              )
            : undefined,
        ),
      )
      .orderBy(asc(tags.kind), asc(tags.position), asc(tags.id))
      .limit(limit + 1);
    return pageOf(rows, limit, (r) => [r.kind, r.position, r.id], (r) => r.map(tagDto));
  }

  /** Adds a tag at the end of its kind. */
  @Post()
  @ApiCreatedResponse({ type: TagDto })
  @ApiConflictResponse({ type: ProblemDto, description: "tag_exists" })
  async create(@Session() session: UserSession, @Body() body: CreateTagDto): Promise<TagDto> {
    const userId = session.user.id;
    try {
      const row = await userTransaction(this.db, userId, async (tx) => {
        const [last] = await tx.select({ max: max(tags.position) }).from(tags).where(and(eq(tags.userId, userId), eq(tags.kind, body.kind)));
        const [row] = await tx.insert(tags).values({ userId, kind: body.kind, name: body.name.trim(), position: (last?.max ?? -1) + 1 }).returning();
        return row!;
      });
      return tagDto(row);
    } catch (e) {
      if (isUniqueViolation(e)) throw duplicate();
      throw e;
    }
  }

  @Patch(":id")
  @ApiOkResponse({ type: TagDto })
  @ApiNotFoundResponse({ type: ProblemDto })
  @ApiIfMatch(TagDto)
  async update(@Session() session: UserSession, @Param("id", UUID) id: string, @Body() body: UpdateTagDto, @Headers("if-match") ifMatchHeader: string | undefined): Promise<TagDto> {
    const userId = session.user.id;
    const ifMatch = ifMatchVersion(ifMatchHeader);
    try {
      return await userTransaction(this.db, userId, async (tx) => {
        const [row] = await tx.select().from(tags).where(and(eq(tags.id, id), eq(tags.userId, userId)));
        if (!row) throw notFound();
        if (ifMatch != null && ifMatch !== row.version) throw versionConflict(tagDto(row));
        const [updated] = await tx
          .update(tags)
          .set({ ...(body.name !== undefined ? { name: body.name.trim() } : {}), version: sql`${tags.version} + 1` })
          .where(eq(tags.id, id))
          .returning();
        return tagDto(updated!);
      });
    } catch (e) {
      if (isUniqueViolation(e)) throw duplicate();
      throw e;
    }
  }

  /** Removes the tag from every trade too. */
  @Delete(":id")
  @HttpCode(204)
  @ApiNoContentResponse({ description: "Removed" })
  @ApiNotFoundResponse({ type: ProblemDto })
  async delete(@Session() session: UserSession, @Param("id", UUID) id: string): Promise<void> {
    const userId = session.user.id;
    await userTransaction(this.db, userId, async (tx) => {
      const [row] = await tx.delete(tags).where(and(eq(tags.id, id), eq(tags.userId, userId))).returning();
      if (!row) throw notFound();
      await tx
        .update(tags)
        .set({ position: sql`${tags.position} - 1` })
        .where(and(eq(tags.userId, userId), eq(tags.kind, row.kind), sql`${tags.position} > ${row.position}`));
    });
  }

  /** Puts one kind's tags in this order. */
  @Post("reorder")
  @HttpCode(200)
  @ApiOkResponse({ type: [TagDto] })
  @ApiBadRequestResponse({ type: ProblemDto })
  async reorder(@Session() session: UserSession, @Body() body: ReorderTagsDto): Promise<TagDto[]> {
    const userId = session.user.id;
    return userTransaction(this.db, userId, async (tx) => {
      const own = await tx.select().from(tags).where(and(eq(tags.userId, userId), eq(tags.kind, body.kind)));
      const ids = new Set(own.map((t) => t.id));
      if (body.tagIds.length !== ids.size || new Set(body.tagIds).size !== ids.size || body.tagIds.some((t) => !ids.has(t))) {
        throw new BadRequestException({ code: "tag_ids_mismatch", detail: "List every tag of that kind once" });
      }
      for (const [position, id] of body.tagIds.entries()) {
        await tx.update(tags).set({ position, version: sql`${tags.version} + 1` }).where(and(eq(tags.id, id), sql`${tags.position} <> ${position}`));
      }
      const rows = await tx.select().from(tags).where(and(eq(tags.userId, userId), eq(tags.kind, body.kind))).orderBy(asc(tags.position));
      return rows.map(tagDto);
    });
  }
}
