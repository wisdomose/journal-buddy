import { z } from "zod";
import type { FxRow } from "../calc/index.js";

/**
 * Frankfurter v2 (https://frankfurter.dev). `GET /v2/rates?base=EUR&quotes=USD,JPY&from=…&to=…`
 * answers a flat JSON array, one object per currency per day:
 *
 *   [{"date":"2026-12-01","base":"EUR","quote":"JPY","rate":174.28}, …]
 *
 * Rates are blended across providers by default and exist for weekend dates too. An unknown
 * currency is refused with 422 `{"status":422,"message":"invalid currency: XYZ"}`.
 * `GET /v2/currencies` lists what it knows: `[{"iso_code":"AED", …}, …]`.
 */

/** A number from the JSON as its source text. */
class JsonNumber {
  constructor(readonly source: string) {}
}

/**
 * Parses JSON with every number kept as its source text, so a rate like 0.0058419 reaches decimal.js
 * digit for digit (JSON.parse's reviver gets the source text of each number: ES2025 JSON.parse
 * source text access, in Node since 21).
 */
function parseExact(text: string): unknown {
  const reviver = (_key: string, value: unknown, context?: { source?: string }) =>
    typeof value === "number" ? new JsonNumber(context?.source ?? String(value)) : value;
  return JSON.parse(text, reviver);
}

const rateRow = z.object({
  date: z.iso.date(),
  base: z.string().regex(/^[A-Z]{3,5}$/),
  quote: z.string().regex(/^[A-Z]{3,5}$/),
  /** A JSON number, kept as the exact digits Frankfurter sent, never through a float. */
  rate: z
    .instanceof(JsonNumber)
    .transform((n) => n.source)
    .pipe(z.string().regex(/^\d+(\.\d+)?([eE][+-]?\d+)?$/)),
});
const currencyRow = z.object({ iso_code: z.string() });


/** The rows of a `/v2/rates` response. Throws if the body is not what the docs describe. */
export function parseRates(body: string): FxRow[] {
  return z.array(rateRow).parse(parseExact(body));
}

/** The currency codes of a `/v2/currencies` response. */
export function parseCurrencies(body: string): string[] {
  return z
    .array(currencyRow)
    .parse(JSON.parse(body))
    .map((c) => c.iso_code);
}

export class FrankfurterError extends Error {}

export class FrankfurterClient {
  constructor(
    private readonly baseUrl: string,
    private readonly timeoutMs = 20_000,
  ) {}

  private async get(path: string, query: Record<string, string> = {}): Promise<string> {
    const url = new URL(path, this.baseUrl);
    for (const [key, value] of Object.entries(query)) url.searchParams.set(key, value);
    const res = await fetch(url, { headers: { accept: "application/json" }, signal: AbortSignal.timeout(this.timeoutMs) });
    const body = await res.text();
    if (!res.ok) throw new FrankfurterError(`Frankfurter ${url.pathname} answered ${res.status}: ${body.slice(0, 200)}`);
    return body;
  }

  /** Daily rows from `from` to `to` (inclusive, YYYY-MM-DD) for 1 `base` in each of `quotes`. */
  async rates(q: { base: string; quotes: string[]; from: string; to: string }): Promise<FxRow[]> {
    return parseRates(await this.get("/v2/rates", { base: q.base, quotes: q.quotes.join(","), from: q.from, to: q.to }));
  }

  async currencies(): Promise<string[]> {
    return parseCurrencies(await this.get("/v2/currencies"));
  }
}
