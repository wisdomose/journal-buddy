import { sql } from "drizzle-orm";
import type { PgTransactionConfig } from "drizzle-orm/pg-core";
import type { Database, Tx } from "../db/client.js";

/**
 * Takes the user's write lock for the rest of the transaction: a Postgres advisory lock keyed on the
 * user id. Every transaction that writes a user's journal takes it first, before reading what it is
 * about to change, so one user's writes run one at a time:
 *
 * - rule breaks are judged from the other trades of a day (PLAN.md §5), which a parallel write could
 *   change between the read and the commit (two trades both seeing "first of the day");
 * - the same new trade sent twice at once finds the first one instead of a duplicate key;
 * - every write also takes the user's sync number (`journal.next_sync_seq`), whose row lock is held
 *   to commit, and taking this lock first keeps that from deadlocking with row locks.
 *
 * Re-entrant: taking it again in the same transaction is free.
 */
export async function lockUser(tx: Tx, userId: string): Promise<void> {
  await tx.execute(sql`select pg_advisory_xact_lock(hashtextextended(${userId}, 0))`);
}

/** A transaction that starts by taking the user's write lock. */
export function userTransaction<T>(
  db: Database,
  userId: string,
  fn: (tx: Parameters<Parameters<Database["transaction"]>[0]>[0]) => Promise<T>,
  config?: PgTransactionConfig,
): Promise<T> {
  return db.transaction(async (tx) => {
    await lockUser(tx, userId);
    return fn(tx);
  }, config);
}
