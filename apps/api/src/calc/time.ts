import { Temporal } from "temporal-polyfill";

/**
 * Time zones through Temporal, the date-time API that is part of JavaScript itself (ES2026) and
 * mirrors java.time on Android. Node 24 doesn't ship it yet, so `temporal-polyfill` provides it;
 * when Node does, this import becomes the global and nothing else changes.
 */

export type InstantInput = Date | string | Temporal.Instant;

export function toInstant(at: InstantInput): Temporal.Instant {
  if (at instanceof Temporal.Instant) return at;
  if (at instanceof Date) return Temporal.Instant.fromEpochMilliseconds(at.getTime());
  return Temporal.Instant.from(at);
}

/** The trading day an instant belongs to: its calendar date on the user's clock (YYYY-MM-DD). */
export function tradingDay(at: InstantInput, timeZone: string): string {
  return toInstant(at).toZonedDateTimeISO(timeZone).toPlainDate().toString();
}

export const SESSIONS = ["asia", "london", "new_york", "overlap"] as const;
export type Session = (typeof SESSIONS)[number];

/**
 * Built-in sessions, each on its own city's wall clock so they follow that city's clock changes.
 * Start included, end excluded. Not editable and not stored (PLAN.md §5).
 */
export const SESSION_HOURS = {
  asia: { timeZone: "Asia/Tokyo", start: "09:00", end: "18:00" },
  london: { timeZone: "Europe/London", start: "08:00", end: "17:00" },
  new_york: { timeZone: "America/New_York", start: "08:00", end: "17:00" },
} as const;

function inside(instant: Temporal.Instant, hours: { timeZone: string; start: string; end: string }): boolean {
  const time = instant.toZonedDateTimeISO(hours.timeZone).toPlainTime();
  return (
    Temporal.PlainTime.compare(time, Temporal.PlainTime.from(hours.start)) >= 0 &&
    Temporal.PlainTime.compare(time, Temporal.PlainTime.from(hours.end)) < 0
  );
}

/**
 * The session containing an entry time. London and New York together are Overlap; Asia and London
 * together (London's first hour) are London; outside every session there is none.
 */
export function sessionAt(at: InstantInput): Session | null {
  const instant = toInstant(at);
  const london = inside(instant, SESSION_HOURS.london);
  const newYork = inside(instant, SESSION_HOURS.new_york);
  if (london && newYork) return "overlap";
  if (london) return "london";
  if (newYork) return "new_york";
  if (inside(instant, SESSION_HOURS.asia)) return "asia";
  return null;
}
