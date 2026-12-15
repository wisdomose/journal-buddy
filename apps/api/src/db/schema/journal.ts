import { pgSchema } from "drizzle-orm/pg-core";

/** Journal data (§6 of the plan). The tables arrive in M1/M2; M0 only creates the schema. */
export const journalSchema = pgSchema("journal");
