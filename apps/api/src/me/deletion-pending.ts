import { eq } from "drizzle-orm";
import type { Tx } from "../db/client.js";
import { accountDeletions } from "../db/schema/index.js";

/** Whether the user asked for their account to be deleted and it isn't gone yet (PLAN.md §4). */
export async function deletionPending(db: Tx, userId: string): Promise<boolean> {
  const [row] = await db.select({ userId: accountDeletions.userId }).from(accountDeletions).where(eq(accountDeletions.userId, userId));
  return row != null;
}
