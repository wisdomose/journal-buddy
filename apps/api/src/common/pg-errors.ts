/** A unique index refused the row (Postgres 23505), as Drizzle wraps it or as pg throws it. */
export function isUniqueViolation(error: unknown): boolean {
  const e = error as { code?: string; cause?: { code?: string } };
  return e?.code === "23505" || e?.cause?.code === "23505";
}
