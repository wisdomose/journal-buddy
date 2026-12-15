import { fileURLToPath } from "node:url";
import { migrate } from "drizzle-orm/node-postgres/migrator";
import { createDatabase, createPool } from "./client.js";

/** The drizzle-kit migrations folder; it sits beside `src`/`dist` in the source tree and in the image. */
export const migrationsFolder = fileURLToPath(new URL("../../drizzle", import.meta.url));

export async function runMigrations(databaseUrl: string): Promise<void> {
  const pool = createPool(databaseUrl);
  try {
    await migrate(createDatabase(pool), {
      migrationsFolder,
      migrationsSchema: "journal",
      migrationsTable: "__drizzle_migrations",
    });
  } finally {
    await pool.end();
  }
}

// Run directly (`node dist/db/migrate.js`), as the container does before starting the server.
if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const url = process.env.DATABASE_URL;
  if (!url) throw new Error("DATABASE_URL is not set");
  await runMigrations(url);
  console.log("Migrations applied");
}
