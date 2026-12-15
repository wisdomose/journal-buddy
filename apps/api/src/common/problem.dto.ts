import type { Type } from "@nestjs/common";
import { ApiProperty, ApiPropertyOptional } from "@nestjs/swagger";

/** An error under /api/v1: `application/problem+json` (RFC 9457) with a stable `code` (PLAN.md §7). */
export class ProblemDto {
  @ApiProperty({ example: "about:blank" }) type!: string;
  @ApiProperty({ example: "Conflict" }) title!: string;
  @ApiProperty({ example: 409 }) status!: number;
  @ApiProperty({ example: "version_conflict", description: "Stable machine-readable error code" }) code!: string;
  @ApiPropertyOptional({ description: "What went wrong, in a few words" }) detail?: string;
}

const conflictTypes = new Map<Type<unknown>, Type<unknown>>();

/**
 * The 409 body for a resource: a problem whose `current` is the server's copy (If-Match mismatch).
 * One named class per resource, so the OpenAPI document types `current`.
 */
export function ConflictOf<T>(type: Type<T>): Type<ProblemDto & { current: T }> {
  const existing = conflictTypes.get(type);
  if (existing) return existing as Type<ProblemDto & { current: T }>;
  class Conflict extends ProblemDto {
    @ApiProperty({ type, description: "The server's current copy" }) current!: T;
  }
  Object.defineProperty(Conflict, "name", { value: `${type.name.replace(/Dto$/, "")}ConflictDto` });
  conflictTypes.set(type, Conflict);
  return Conflict;
}
