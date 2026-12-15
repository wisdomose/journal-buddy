import { drizzle, type NodePgDatabase } from "drizzle-orm/node-postgres";
import pg from "pg";
import * as schema from "./schema/index.js";

export type Database = NodePgDatabase<typeof schema>;

export function createPool(databaseUrl: string): pg.Pool {
  return new pg.Pool({ connectionString: databaseUrl, max: 10 });
}

export function createDatabase(pool: pg.Pool): Database {
  return drizzle({ client: pool, schema });
}

export const PG_POOL = Symbol("PG_POOL");
export const DATABASE = Symbol("DATABASE");

/** A transaction or the database itself: what a query helper runs on. */
export type Tx = Parameters<Parameters<Database["transaction"]>[0]>[0] | Database;
