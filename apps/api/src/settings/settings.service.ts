import { Inject, Injectable } from "@nestjs/common";
import { eq } from "drizzle-orm";
import { Temporal } from "temporal-polyfill";
import { SESSION_HOURS, type Session } from "../calc/index.js";
import { DATABASE, type Database } from "../db/client.js";
import { userSettings } from "../db/schema/index.js";

export type UserSettingsRow = typeof userSettings.$inferSelect;
type Db = Pick<Database, "select" | "insert">;

export const DEFAULT_TIMEZONE = "Africa/Lagos";

@Injectable()
export class SettingsService {
  constructor(@Inject(DATABASE) private readonly db: Database) {}

  /** The user's settings, created with the defaults (Africa/Lagos, R, USD) on first access. */
  async get(userId: string, db: Db = this.db): Promise<UserSettingsRow> {
    const [existing] = await db.select().from(userSettings).where(eq(userSettings.userId, userId));
    if (existing) return existing;
    await db.insert(userSettings).values({ userId, timezone: DEFAULT_TIMEZONE }).onConflictDoNothing();
    const [created] = await db.select().from(userSettings).where(eq(userSettings.userId, userId));
    return created!;
  }

  async timeZone(userId: string, db: Db = this.db): Promise<string> {
    return (await this.get(userId, db)).timezone;
  }
}

/** One built-in session on a given day, on the user's clock. */
export interface SessionTimes {
  session: Session;
  start: string;
  end: string;
}

const hhmm = (t: Temporal.ZonedDateTime) => t.toPlainTime().toString({ smallestUnit: "minute" });

/**
 * The built-in sessions on `date`, converted to `timeZone` (Session times sheet, PLAN.md §15.2).
 * Each session is on its own city's clock that day; Overlap is London and New York together.
 */
export function sessionTimesOn(date: Temporal.PlainDate, timeZone: string): SessionTimes[] {
  const span = (h: { timeZone: string; start: string; end: string }) => ({
    start: date.toZonedDateTime({ timeZone: h.timeZone, plainTime: Temporal.PlainTime.from(h.start) }).withTimeZone(timeZone),
    end: date.toZonedDateTime({ timeZone: h.timeZone, plainTime: Temporal.PlainTime.from(h.end) }).withTimeZone(timeZone),
  });
  const asia = span(SESSION_HOURS.asia);
  const london = span(SESSION_HOURS.london);
  const newYork = span(SESSION_HOURS.new_york);
  const later = (a: Temporal.ZonedDateTime, b: Temporal.ZonedDateTime) => (Temporal.ZonedDateTime.compare(a, b) >= 0 ? a : b);
  const earlier = (a: Temporal.ZonedDateTime, b: Temporal.ZonedDateTime) => (Temporal.ZonedDateTime.compare(a, b) <= 0 ? a : b);
  return [
    { session: "asia", start: hhmm(asia.start), end: hhmm(asia.end) },
    { session: "london", start: hhmm(london.start), end: hhmm(london.end) },
    { session: "overlap", start: hhmm(later(london.start, newYork.start)), end: hhmm(earlier(london.end, newYork.end)) },
    { session: "new_york", start: hhmm(newYork.start), end: hhmm(newYork.end) },
  ];
}
