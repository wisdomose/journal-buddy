import { type Column, getTableName, type SQL, sql } from "drizzle-orm";

/**
 * A column written with its table's name. Drizzle writes the columns of a select field bare when the
 * query has one table, so inside a subquery there `"id"` would mean the subquery's own table: every
 * column a correlated subquery names goes through this.
 */
export const qualified = (column: Column): SQL => sql`${sql.identifier(getTableName(column.table))}.${sql.identifier(column.name)}`;
