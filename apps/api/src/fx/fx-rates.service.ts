import { Inject, Injectable, Logger } from "@nestjs/common";
import { and, between, eq, inArray, lt, max, min, sql } from "drizzle-orm";
import { Temporal } from "temporal-polyfill";
import { type ChosenRate, chooseRate } from "../calc/index.js";
import { DATABASE, type Database } from "../db/client.js";
import { fxRates, instruments, tradingAccounts, userSettings } from "../db/schema/index.js";
import { FrankfurterClient } from "./frankfurter.js";

/** Rows are stored as Frankfurter's default: 1 EUR = rate × quote. Every other pair crosses through EUR (calc/fx.ts). */
export const FX_BASE = "EUR";

/** Account currencies the app offers, fetched even before any account uses them. */
export const ACCOUNT_CURRENCIES = ["USD", "EUR", "GBP", "JPY", "CHF", "CAD", "AUD", "NZD"] as const;

/** Days of history every needed currency has: a currency without a row this far back is backfilled. */
export const BACKFILL_DAYS = 30;
/** Days re-fetched before a currency's latest stored date: blended rates can still shift for a day or two. */
const REFRESH_DAYS = 3;
/** The longest gap the daily run fills for one currency, and the longest range asked of Frankfurter at once. */
const MAX_RANGE_DAYS = 366;
/** Days of stored rows read at a time when looking back for a date the pair resolves on. */
const LOOKBACK_WINDOW_DAYS = 31;

/** USDT is priced as USD (PLAN.md §5), so it never needs its own rate. */
const normalise = (ccy: string) => {
  const upper = ccy.toUpperCase();
  return upper === "USDT" ? "USD" : upper;
};

/** The stored history of one quote currency (EUR-based rows). */
export interface Coverage {
  earliest: string;
  latest: string;
}

/** One request to Frankfurter: these quotes, every day from `from` to `to` inclusive. */
export interface FxFetch {
  from: string;
  to: string;
  quotes: string[];
}

export interface FxRunResult {
  to: string;
  currencies: string[];
  fetches: (FxFetch & { rows: number })[];
  rows: number;
}

/** Ranges with the same dates become one request; requests are ordered by start date, then quotes. */
function groupFetches(ranges: { quote: string; from: Temporal.PlainDate; to: Temporal.PlainDate }[]): FxFetch[] {
  const groups = new Map<string, FxFetch>();
  for (const { quote, from, to } of ranges) {
    // Frankfurter is asked for at most a year per request.
    for (let start = from; Temporal.PlainDate.compare(start, to) <= 0; start = start.add({ days: MAX_RANGE_DAYS })) {
      const endCap = start.add({ days: MAX_RANGE_DAYS - 1 });
      const end = Temporal.PlainDate.compare(endCap, to) < 0 ? endCap : to;
      const key = `${start.toString()}/${end.toString()}`;
      const group = groups.get(key) ?? { from: start.toString(), to: end.toString(), quotes: [] };
      group.quotes.push(quote);
      groups.set(key, group);
    }
  }
  const fetches = [...groups.values()];
  for (const f of fetches) f.quotes.sort();
  return fetches.sort((a, b) => a.from.localeCompare(b.from) || a.quotes.join(",").localeCompare(b.quotes.join(",")));
}

/**
 * What the daily run fetches, per currency (PLAN.md §7): one with no row on or before
 * today − 30 days (new, or never backfilled) gets the last 30 days; the rest are re-fetched from
 * 3 days before their own latest stored date (at most a year back), up to today.
 */
export function planDailyFetches(today: Temporal.PlainDate, currencies: readonly string[], coverage: ReadonlyMap<string, Coverage>): FxFetch[] {
  const backfillFrom = today.subtract({ days: BACKFILL_DAYS });
  const earliest = today.subtract({ days: MAX_RANGE_DAYS });
  return groupFetches(
    currencies.map((quote) => {
      const stored = coverage.get(quote);
      if (!stored || Temporal.PlainDate.compare(Temporal.PlainDate.from(stored.earliest), backfillFrom) > 0) {
        return { quote, from: backfillFrom, to: today };
      }
      let from = Temporal.PlainDate.from(stored.latest).subtract({ days: REFRESH_DAYS });
      if (Temporal.PlainDate.compare(from, earliest) < 0) from = earliest;
      if (Temporal.PlainDate.compare(from, today) > 0) from = today;
      return { quote, from, to: today };
    }),
  );
}

@Injectable()
export class FxRatesService {
  private readonly logger = new Logger(FxRatesService.name);

  constructor(
    @Inject(DATABASE) private readonly db: Database,
    private readonly frankfurter: FrankfurterClient,
  ) {}

  /** Whether any rate is stored yet. */
  async isEmpty(): Promise<boolean> {
    const [row] = await this.db.select({ latest: max(fxRates.date) }).from(fxRates);
    return row?.latest == null;
  }

  /**
   * `wanted` normalised (USDT is USD), without EUR (the base), limited to what Frankfurter knows, so
   * one odd code can't fail a whole fetch. Sorted.
   */
  private async fetchable(wanted: Iterable<string>): Promise<string[]> {
    const set = new Set<string>();
    for (const ccy of wanted) set.add(normalise(ccy));
    set.delete(FX_BASE);
    const supported = new Set(await this.frankfurter.currencies());
    const skipped = [...set].filter((c) => !supported.has(c));
    if (skipped.length) this.logger.warn(`Frankfurter has no rate for ${skipped.join(", ")}; skipped`);
    return [...set].filter((c) => supported.has(c)).sort();
  }

  /**
   * Every currency a trade could need converting from or into: instrument quote currencies, account
   * and base currencies in use, and the fixed account-currency list.
   */
  async neededCurrencies(): Promise<string[]> {
    const [quotes, accounts, settings] = await Promise.all([
      this.db.selectDistinct({ ccy: instruments.quoteCcy }).from(instruments),
      this.db.selectDistinct({ ccy: tradingAccounts.accountCurrency }).from(tradingAccounts),
      this.db.selectDistinct({ ccy: userSettings.baseCurrency }).from(userSettings),
    ]);
    return this.fetchable([...ACCOUNT_CURRENCIES, ...[...quotes, ...accounts, ...settings].map((r) => r.ccy)]);
  }

  /** The earliest and latest stored date of each of `quotes` that has any row. */
  async coverage(quotes: readonly string[]): Promise<Map<string, Coverage>> {
    if (quotes.length === 0) return new Map();
    const rows = await this.db
      .select({ quote: fxRates.quote, earliest: min(fxRates.date), latest: max(fxRates.date) })
      .from(fxRates)
      .where(and(eq(fxRates.base, FX_BASE), inArray(fxRates.quote, [...quotes])))
      .groupBy(fxRates.quote);
    return new Map(rows.map((r) => [r.quote, { earliest: r.earliest!, latest: r.latest! }]));
  }

  /** The daily run: backfills currencies short of 30 days of history, refreshes the rest. Idempotent. */
  async run(now: Temporal.Instant = Temporal.Now.instant()): Promise<FxRunResult> {
    const today = now.toZonedDateTimeISO("UTC").toPlainDate();
    const currencies = await this.neededCurrencies();
    const fetches = await this.fetchAndStore(planDailyFetches(today, currencies, await this.coverage(currencies)));
    const rows = fetches.reduce((n, f) => n + f.rows, 0);
    return { to: today.toString(), currencies, fetches, rows };
  }

  /**
   * Makes sure `currencies` have rates from `fromDate` (YYYY-MM-DD) on, for trades older than the
   * daily run keeps (a CSV import, say): a currency with no row on or before `fromDate` gets the
   * days from `fromDate` up to its first stored row, or up to today when it has none.
   */
  async ensureRates(
    currencies: readonly string[],
    fromDate: string,
    now: Temporal.Instant = Temporal.Now.instant(),
  ): Promise<{ fetches: (FxFetch & { rows: number })[]; rows: number }> {
    const today = now.toZonedDateTimeISO("UTC").toPlainDate();
    const from = Temporal.PlainDate.from(fromDate);
    if (Temporal.PlainDate.compare(from, today) > 0) return { fetches: [], rows: 0 };
    const quotes = await this.fetchable(currencies);
    const coverage = await this.coverage(quotes);
    const ranges = quotes.flatMap((quote) => {
      const stored = coverage.get(quote);
      if (!stored) return [{ quote, from, to: today }];
      const first = Temporal.PlainDate.from(stored.earliest);
      return Temporal.PlainDate.compare(first, from) > 0 ? [{ quote, from, to: first.subtract({ days: 1 }) }] : [];
    });
    const fetches = await this.fetchAndStore(groupFetches(ranges));
    return { fetches, rows: fetches.reduce((n, f) => n + f.rows, 0) };
  }

  /**
   * The rate the server uses for a trade (PLAN.md §5): calc's chooseRate over the stored rows, looking
   * back a window at a time until a date resolves the pair or nothing older is stored.
   */
  async chooseStoredRate(from: string, to: string, on: string): Promise<ChosenRate | null> {
    let end = Temporal.PlainDate.from(on);
    for (;;) {
      const start = end.subtract({ days: LOOKBACK_WINDOW_DAYS - 1 });
      const rows = await this.db
        .select({ date: fxRates.date, base: fxRates.base, quote: fxRates.quote, rate: fxRates.rate })
        .from(fxRates)
        .where(between(fxRates.date, start.toString(), end.toString()));
      const chosen = chooseRate(rows, from, to, on);
      if (chosen) return chosen;
      const [older] = await this.db.select({ latest: max(fxRates.date) }).from(fxRates).where(lt(fxRates.date, start.toString()));
      if (older?.latest == null) return null;
      end = Temporal.PlainDate.from(older.latest);
    }
  }

  /** One Frankfurter request per fetch; rows upserted, so a repeat changes nothing. */
  private async fetchAndStore(fetches: FxFetch[]): Promise<(FxFetch & { rows: number })[]> {
    const done: (FxFetch & { rows: number })[] = [];
    for (const f of fetches) {
      const wanted = new Set(f.quotes);
      const rows = await this.frankfurter.rates({ base: FX_BASE, quotes: f.quotes, from: f.from, to: f.to });
      const values = rows
        .filter((r) => r.base === FX_BASE && wanted.has(r.quote) && r.date >= f.from && r.date <= f.to)
        .map((r) => ({ date: r.date, base: r.base, quote: r.quote, rate: String(r.rate) }));
      if (values.length > 0) {
        await this.db
          .insert(fxRates)
          .values(values)
          .onConflictDoUpdate({
            target: [fxRates.base, fxRates.quote, fxRates.date],
            set: { rate: sql`excluded.rate`, updatedAt: sql`now()` },
            setWhere: sql`${fxRates.rate} is distinct from excluded.rate`,
          });
      }
      this.logger.log(`FX rates ${f.from} to ${f.to}: ${values.length} rows for ${f.quotes.join(", ")}`);
      done.push({ ...f, rows: values.length });
    }
    return done;
  }
}
