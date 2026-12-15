import { applyDecorators, BadRequestException, ConflictException, type Type } from "@nestjs/common";
import { ApiConflictResponse, ApiExtension, ApiHeader } from "@nestjs/swagger";
import { ConflictOf } from "./problem.dto.js";

/**
 * Optimistic concurrency (PLAN.md §7): every update accepts `If-Match: <version>`. Accepts `3`,
 * `"3"` and `W/"3"`; null when the header is absent.
 */
export function ifMatchVersion(header: string | string[] | undefined): number | null {
  const value = Array.isArray(header) ? header[0] : header;
  if (value == null || value.trim() === "") return null;
  const match = /^\s*(?:W\/)?"?(\d{1,9})"?\s*$/.exec(value);
  if (!match) throw new BadRequestException({ code: "bad_if_match", detail: "If-Match must be a version number" });
  return Number(match[1]);
}

/** 409 with the server's copy. */
export function versionConflict(current: unknown, detail = "Changed on the server"): ConflictException {
  return new ConflictException({ code: "version_conflict", detail, current });
}

/** Throws a 409 with `current()` when If-Match is given and differs from `version`. */
export async function checkVersion(expected: number | null, version: number, current: () => Promise<unknown>): Promise<void> {
  if (expected != null && expected !== version) throw versionConflict(await current());
}

/** The If-Match header and the 409 it can cause, in the OpenAPI document. */
export function ApiIfMatch(type: Type<unknown>) {
  return applyDecorators(
    ApiHeader({ name: "If-Match", required: false, description: "The version last read; a different server version answers 409 with the server's copy" }),
    ApiConflictResponse({ type: ConflictOf(type), description: "If-Match differs from the server's version; `current` is the server's copy" }),
  );
}

/** Marks an operation whose success response carries `ETag: "<version>"`; the document builder adds the header. */
export const ETAG_EXTENSION = "x-etag";
export const ApiETag = () => ApiExtension(ETAG_EXTENSION, true);
