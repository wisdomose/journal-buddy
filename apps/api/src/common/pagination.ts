import { BadRequestException, type Type } from "@nestjs/common";
import { ApiProperty, ApiPropertyOptional } from "@nestjs/swagger";
import { Type as TransformType } from "class-transformer";
import { IsInt, IsOptional, IsString, Max, MaxLength, Min } from "class-validator";
import { type SQL, sql } from "drizzle-orm";

export const DEFAULT_PAGE_SIZE = 50;
export const MAX_PAGE_SIZE = 200;

/** Cursor pagination (PLAN.md §7): `limit` items after the opaque `cursor` a previous page returned. */
export class PageQuery {
  @ApiPropertyOptional({ minimum: 1, maximum: MAX_PAGE_SIZE, default: DEFAULT_PAGE_SIZE })
  @IsOptional()
  @TransformType(() => Number)
  @IsInt()
  @Min(1)
  @Max(MAX_PAGE_SIZE)
  limit?: number;

  @ApiPropertyOptional({ description: "nextCursor from the previous page" })
  @IsOptional()
  @IsString()
  @MaxLength(512)
  cursor?: string;
}

/** A cursor is the last item's sort key, opaque to the client. */
export function encodeCursor(key: readonly (string | number)[]): string {
  return Buffer.from(JSON.stringify(key)).toString("base64url");
}

/** What one element of a cursor must be: checked before it reaches SQL, so a tampered cursor is a 400, not a 500. */
export type CursorPart = "uuid" | "timestamp" | "date" | "int" | readonly string[];

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ISO_RE = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,6})?Z$/;

function partOk(value: unknown, part: CursorPart): boolean {
  if (part === "uuid") return typeof value === "string" && UUID_RE.test(value);
  if (part === "timestamp") return typeof value === "string" && ISO_RE.test(value) && Number.isFinite(Date.parse(value));
  if (part === "date") return typeof value === "string" && /^\d{4}-\d{2}-\d{2}$/.test(value) && Number.isFinite(Date.parse(value));
  if (part === "int") return typeof value === "number" && Number.isSafeInteger(value) && Math.abs(value) <= 2_147_483_647;
  return typeof value === "string" && part.includes(value);
}

const badCursor = () => new BadRequestException({ code: "bad_cursor", detail: "Invalid cursor" });

/** The key a cursor carries, each element checked against `parts`; null without a cursor. */
export function decodeCursor<const P extends readonly CursorPart[]>(cursor: string | undefined, parts: P): { [K in keyof P]: P[K] extends "int" ? number : string } | null {
  if (cursor == null) return null;
  let key: unknown;
  try {
    key = JSON.parse(Buffer.from(cursor, "base64url").toString("utf8"));
  } catch {
    throw badCursor();
  }
  if (!Array.isArray(key) || key.length !== parts.length || !key.every((v, i) => partOk(v, parts[i]!))) throw badCursor();
  return key as { [K in keyof P]: P[K] extends "int" ? number : string };
}

/** Rows strictly after the cursor's key in a keyset ordered by `columns`, all ascending or all descending. */
export function afterKey(columns: readonly SQL[], values: readonly SQL[], direction: "asc" | "desc"): SQL {
  return sql`(${sql.join([...columns], sql`, `)}) ${direction === "asc" ? sql`>` : sql`<`} (${sql.join([...values], sql`, `)})`;
}

/** Splits a fetched `limit + 1` rows into the page and the next cursor. */
export function pageOf<R, T>(rows: R[], limit: number, key: (row: R) => (string | number)[], map: (rows: R[]) => T[]): { items: T[]; nextCursor: string | null } {
  const more = rows.length > limit;
  const page = more ? rows.slice(0, limit) : rows;
  return { items: map(page), nextCursor: more ? encodeCursor(key(page[page.length - 1]!)) : null };
}

const pageTypes = new Map<Type<unknown>, Type<unknown>>();

/** The page envelope for a list, named after its item type for the OpenAPI document. */
export function PageOf<T>(type: Type<T>): Type<{ items: T[]; nextCursor: string | null }> {
  const existing = pageTypes.get(type);
  if (existing) return existing as Type<{ items: T[]; nextCursor: string | null }>;
  class Page {
    @ApiProperty({ type: [type] }) items!: T[];
    @ApiProperty({ type: String, nullable: true, description: "Pass as `cursor` for the next page; null on the last page" })
    nextCursor!: string | null;
  }
  Object.defineProperty(Page, "name", { value: `${type.name.replace(/Dto$/, "")}PageDto` });
  pageTypes.set(type, Page);
  return Page;
}
