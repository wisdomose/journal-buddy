/**
 * Awaits Drizzle queries one after another. Drizzle builds run only when awaited, and a transaction
 * is one Postgres connection that takes one query at a time, so Promise.all over them would queue
 * on the client (which pg deprecates).
 */
export async function inOrder<T extends readonly unknown[]>(queries: T): Promise<{ -readonly [K in keyof T]: Awaited<T[K]> }> {
  const results: unknown[] = [];
  for (const query of queries) results.push(await query);
  return results as { -readonly [K in keyof T]: Awaited<T[K]> };
}
