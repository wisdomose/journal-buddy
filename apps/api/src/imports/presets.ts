import { createHash } from "node:crypto";
import { parse } from "csv-parse/sync";
import type { Decimal } from "decimal.js";
import { Temporal } from "temporal-polyfill";
import { dec, roundMoney } from "../calc/index.js";
import { decimalPattern } from "../common/validation.js";
import type { dataSource } from "../db/schema/index.js";

/**
 * Reading a broker's trade history CSV (PLAN.md §7, CSV import). A preset is a column mapping for
 * one broker's export; a custom import sends the same mapping itself. Pure: no database, no storage,
 * so a fixture file can be read in a test on its own.
 */

/** What a row can say about a trade. */
export const IMPORT_FIELDS = [
  "externalId",
  "symbol",
  "direction",
  "openedAt",
  "closedAt",
  "entryPrice",
  "exitPrice",
  "size",
  "stopPrice",
  "targetPrice",
  "commission",
  "swap",
  "taxes",
  "pnl",
] as const;
export type ImportField = (typeof IMPORT_FIELDS)[number];
/** Without these a row is not a closed trade. openedAt may be left out (then the close time is used). */
export const REQUIRED_FIELDS = ["symbol", "direction", "closedAt", "entryPrice", "exitPrice", "size"] as const satisfies readonly ImportField[];

/** Date and time layouts; seconds and fractions are optional, a date alone is midnight. ISO may carry its own offset. */
export const DATE_FORMATS = ["YYYY.MM.DD", "YYYY-MM-DD", "DD/MM/YYYY", "MM/DD/YYYY", "DD.MM.YYYY", "ISO"] as const;
export type DateFormat = (typeof DATE_FORMATS)[number];

export interface ImportMapping {
  /**
   * Field → header, matched without case. A header that appears twice (MT4/MT5's two "Price" and
   * "Time" columns) is named "Price#2" for the second; "*" matches anything ("Net (*)"), at most
   * MAX_WILDCARDS times; "a|b" accepts either header (the first found wins).
   */
  columns: Partial<Record<ImportField, string>>;
  /**
   * The clock the file's times are on: an IANA zone, or a named broker clock (FILE_CLOCKS). null: not
   * given, which MT4 and MT5 refuse (their server clock is the broker's, rarely UTC).
   */
  timeZone: string | null;
  dateFormat: DateFormat;
  /** Whether the direction column says how the position opened (buy = long) or how it closed (sell = long). */
  directionOf: "opening" | "closing";
  /** Whether a paid commission, tax or swap is written negative (MT, cTrader) or positive. */
  feesPaidAre: "negative" | "positive";
  /** Whether the P&L column is already net of commission and swap. */
  pnlIncludesFees: boolean;
  /** "1.234,56": commas are the decimal point. null: worked out from the file (see decimalCommaOf). */
  decimalComma: boolean | null;
  /**
   * What the size column counts: lots, units of the base asset (divided by the instrument's contract
   * size), or auto: a cell's own "Lots" or asset suffix says, and a plain number of 1,000 or more on an
   * instrument whose contract is 1,000 or more is units (no one trades 1,000 lots), else lots.
   */
  sizeIn: SizeIn;
  /** The file's symbol → the journal's ("GER30" → "GER40"), after suffixes are cut. */
  symbols: Record<string, string>;
}

export const SIZE_IN = ["lots", "units", "auto"] as const;
export type SizeIn = (typeof SIZE_IN)[number];

/**
 * Named file clocks besides IANA zones. `broker:new-york-close` is the usual MT4/MT5 server clock:
 * New York time + 7 hours, so the trading day rolls at 17:00 New York and the clock is UTC+2 in
 * winter and UTC+3 while the US is on summer time.
 */
export const FILE_CLOCKS = ["broker:new-york-close"] as const;
export const isFileClock = (zone: string) => (FILE_CLOCKS as readonly string[]).includes(zone);
/** Presets whose files are on the broker's server clock: the request must say which (400 timezone_required). */
export const CLOCK_REQUIRED: readonly ImportPreset[] = ["mt4", "mt5"];
/** `*` allowed in one header pattern. */
export const MAX_WILDCARDS = 3;
/** A broker id longer than this is refused for its row. */
export const MAX_EXTERNAL_ID = 128;
/** Cells quoted back in a row error are cut to this many characters. */
export const MAX_ERROR_CELL = 200;

export const IMPORT_PRESETS = ["mt4", "mt5", "ctrader", "bybit", "binance", "custom"] as const;
export type ImportPreset = (typeof IMPORT_PRESETS)[number];

const base: Omit<ImportMapping, "columns" | "dateFormat"> = {
  timeZone: "UTC",
  directionOf: "opening",
  feesPaidAre: "negative",
  pnlIncludesFees: false,
  decimalComma: null,
  sizeIn: "lots",
  symbols: {},
};

/**
 * The column names each export uses. MT4 and MT5 from the terminal's history report (Positions); cTrader
 * from its History tab; Bybit's derivatives Closed P&L; Binance Futures' Position History. The sources
 * are in PLAN.md §7.
 */
export const PRESETS: Record<Exclude<ImportPreset, "custom">, { source: (typeof dataSource.enumValues)[number]; mapping: ImportMapping }> = {
  mt4: {
    source: "mt4",
    mapping: {
      ...base,
      timeZone: null,
      dateFormat: "YYYY.MM.DD",
      columns: {
        externalId: "Ticket",
        openedAt: "Open Time",
        direction: "Type",
        size: "Size",
        symbol: "Item",
        entryPrice: "Price",
        stopPrice: "S / L",
        targetPrice: "T / P",
        closedAt: "Close Time",
        exitPrice: "Price#2",
        commission: "Commission",
        taxes: "Taxes",
        swap: "Swap",
        pnl: "Profit",
      },
    },
  },
  mt5: {
    source: "mt5",
    mapping: {
      ...base,
      timeZone: null,
      dateFormat: "YYYY.MM.DD",
      columns: {
        openedAt: "Time",
        externalId: "Position",
        symbol: "Symbol",
        direction: "Type",
        size: "Volume",
        entryPrice: "Price",
        stopPrice: "S / L",
        targetPrice: "T / P",
        closedAt: "Time#2",
        exitPrice: "Price#2",
        commission: "Commission",
        swap: "Swap",
        pnl: "Profit",
      },
    },
  },
  ctrader: {
    source: "ctrader",
    mapping: {
      ...base,
      dateFormat: "DD/MM/YYYY",
      pnlIncludesFees: true,
      // "1.00 Lots" in the files seen; units when the platform is set to show them (unconfirmed).
      sizeIn: "auto",
      columns: {
        externalId: "ID",
        symbol: "Symbol",
        direction: "Opening direction",
        openedAt: "Opening time",
        closedAt: "Closing time",
        entryPrice: "Entry price",
        exitPrice: "Closing price",
        size: "Closing quantity",
        swap: "Swap",
        commission: "Commissions",
        // The account currency's column comes before the USD one; some versions write plain "Net".
        pnl: "Net (*)|Net",
      },
    },
  },
  bybit: {
    source: "bybit",
    mapping: {
      ...base,
      dateFormat: "YYYY-MM-DD",
      directionOf: "closing",
      pnlIncludesFees: true,
      sizeIn: "units",
      columns: {
        symbol: "Contracts",
        direction: "Closing Direction",
        size: "Qty",
        entryPrice: "Entry Price",
        exitPrice: "Exit Price",
        pnl: "Closed P&L",
        closedAt: "Trade Time(UTC+0)",
      },
    },
  },
  binance: {
    source: "binance",
    mapping: {
      ...base,
      dateFormat: "YYYY-MM-DD",
      pnlIncludesFees: true,
      sizeIn: "units",
      columns: {
        symbol: "Symbol",
        direction: "Side",
        openedAt: "Open Time",
        closedAt: "Close Time",
        entryPrice: "Entry Price",
        exitPrice: "Average Closing Price",
        size: "Closed Volume",
        pnl: "Closing PnL",
      },
    },
  },
};

/** The preset's mapping with the request's changes over it; a custom import starts from nothing. */
export function mappingFor(preset: ImportPreset, overrides: Partial<ImportMapping> | undefined): ImportMapping {
  const start: ImportMapping = preset === "custom" ? { ...base, dateFormat: "ISO", columns: {} } : PRESETS[preset].mapping;
  const symbols: Record<string, string> = {};
  for (const [from, to] of Object.entries(overrides?.symbols ?? {})) symbols[normalizeSymbol(from)] = normalizeSymbol(to);
  // Fields the request left out (validated DTOs carry them as undefined) keep the preset's.
  const given = <T extends object>(o: T | undefined) => Object.fromEntries(Object.entries(o ?? {}).filter(([, v]) => v !== undefined)) as Partial<T>;
  return {
    ...start,
    ...given(overrides),
    columns: { ...start.columns, ...given(overrides?.columns) },
    symbols: { ...start.symbols, ...symbols },
  };
}

/** Fields a mapping still needs; empty when it can read trades. */
export const missingColumns = (mapping: ImportMapping): ImportField[] => REQUIRED_FIELDS.filter((f) => !mapping.columns[f]);

/** Header patterns with more `*` than MAX_WILDCARDS. */
export const overWildcarded = (mapping: ImportMapping): ImportField[] =>
  (Object.entries(mapping.columns) as [ImportField, string | undefined][]).filter(([, spec]) => (spec ?? "").split("*").length - 1 > MAX_WILDCARDS).map(([f]) => f);

// ── Reading ─────────────────────────────────────────────────────────────────────────────────────────

/** A row that became a trade. Money in the account currency; times as ISO instants. */
export interface ParsedTrade {
  row: number;
  externalId: string;
  symbol: string;
  direction: "long" | "short";
  openedAt: string;
  closedAt: string;
  entryPrice: string;
  exitPrice: string;
  /** As the file writes it; sizeUnit says in what. The import turns it into lots (mapping.sizeIn). */
  size: string;
  /** The cell's own unit: "1.00 Lots" → lots, "0.01 BTC" → units, a plain number → null. */
  sizeUnit: "lots" | "units" | null;
  stopPrice: string | null;
  targetPrice: string | null;
  /** A positive cost (our convention, PLAN.md §5). */
  commission: string;
  /** Signed: negative is paid. */
  swapFunding: string;
  brokerPnl: string | null;
}

export interface RowError {
  /** The file's line number (the header is line 1 when it is first). */
  row: number;
  code: string;
  detail: string;
}

export interface ReadResult {
  trades: ParsedTrade[];
  errors: RowError[];
  /** Data rows after the header, empty ones and non-trade rows (deposits, balance lines) not counted. */
  rows: number;
  /** Whether the numbers were read with decimal commas (the mapping's, or worked out from the file). */
  decimalComma: boolean;
}

/** Thrown when the file as a whole can't be read; the import fails with its detail. */
export class FileError extends Error {
  constructor(
    readonly code: string,
    detail: string,
  ) {
    super(detail);
  }
}

/** Header rows are looked for this far down (statements often start with a title block). */
const HEADER_SEARCH_ROWS = 30;
export const MAX_IMPORT_ROWS = 20_000;

const normalizeHeader = (h: string) => h.replace(/\s+/g, " ").trim().toLowerCase();

/**
 * Whether `name` matches a header pattern whose only special character is `*` (any run of characters).
 * Linear: the fixed pieces are found left to right, each at its first place after the one before, which
 * for `*`-only patterns is as good as any other placement. No regular expression, so no backtracking.
 */
export function wildcardMatch(pattern: string, name: string): boolean {
  const parts = pattern.split("*");
  if (parts.length === 1) return pattern === name;
  const first = parts[0]!;
  const last = parts[parts.length - 1]!;
  if (name.length < first.length + last.length || !name.startsWith(first) || !name.endsWith(last)) return false;
  let at = first.length;
  const end = name.length - last.length;
  for (const part of parts.slice(1, -1)) {
    const found = name.indexOf(part, at);
    if (found < 0 || found + part.length > end) return false;
    at = found + part.length;
  }
  return true;
}

/** Which column each mapped field reads, or null when the row is not this file's header. */
function locate(header: string[], columns: ImportMapping["columns"]): Partial<Record<ImportField, number>> | null {
  const names = header.map(normalizeHeader);
  const found: Partial<Record<ImportField, number>> = {};
  for (const [field, spec] of Object.entries(columns) as [ImportField, string][]) {
    let index = -1;
    for (const alternative of spec.split("|")) {
      const match = /^(.*?)(?:#(\d+))?$/.exec(alternative.trim())!;
      const wanted = normalizeHeader(match[1]!);
      const nth = Number(match[2] ?? "1");
      if (wanted === "" || wanted.split("*").length - 1 > MAX_WILDCARDS) continue;
      let seen = 0;
      index = names.findIndex((n) => wildcardMatch(wanted, n) && ++seen === nth);
      if (index >= 0) break;
    }
    if (index < 0) return null;
    found[field] = index;
  }
  return found;
}

/** The symbol as the journal writes it: upper case, no separators, no broker suffix ("eur/usd.pro" → "EURUSD"). */
export function normalizeSymbol(raw: string): string {
  return raw.trim().split(/\s+/)[0]!.toUpperCase().split(/[.#]/)[0]!.replace(/[/\-_]/g, "");
}

/**
 * A number as the file writes it ("1,234.50", "0.10 Lots", "−3") as a plain decimal string; null if
 * it isn't one. Separators are strict, so a misread file fails rather than importing wrong numbers:
 * without decimal commas a comma is only a thousands separator ("1,234,567.5"); with them a dot is only
 * one ("1.234.567,5"). "1,10000" in a decimal-point file is not a number.
 */
export function readNumber(raw: string, decimalComma: boolean): string | null {
  let s = raw.trim().replace(/−/g, "-").replace(/[\s\u00a0']/g, "");
  s = s.replace(/^([+-]?)[^\d.,+-]+/, "$1").replace(/[^\d.,]+$/, "");
  const signed = /^([+-]?)(.*)$/.exec(s)!;
  let body = signed[2]!;
  if (decimalComma) {
    if (/^\d{1,3}(\.\d{3})+(,\d+)?$/.test(body)) body = body.replace(/\./g, "").replace(",", ".");
    else if (/^\d*,\d+$|^\d+$/.test(body)) body = body.replace(",", ".");
    else return null;
  } else {
    if (/^\d{1,3}(,\d{3})+(\.\d+)?$/.test(body)) body = body.replace(/,/g, "");
    else if (!/^\d+(\.\d+)?$|^\.\d+$/.test(body)) return null;
  }
  return plain(dec(`${signed[1] === "-" ? "-" : ""}${body.startsWith(".") ? "0" : ""}${body}`));
}

/** The unit a quantity cell names after its number: "1.00 Lots" → lots, "0.01 BTC" → units, none → null. */
export function unitOf(raw: string): "lots" | "units" | null {
  const unit = /[\d.,]\s*([A-Za-z]+)\s*$/.exec(raw.trim())?.[1]?.toLowerCase();
  if (!unit) return null;
  return unit === "lot" || unit === "lots" ? "lots" : "units";
}

/** A cell quoted in a row error, cut to MAX_ERROR_CELL characters. */
export const quoteCell = (raw: string) => (raw.length > MAX_ERROR_CELL ? `${raw.slice(0, MAX_ERROR_CELL)}…` : raw);

const DATE_PARTS: Record<Exclude<DateFormat, "ISO">, { pattern: RegExp; order: ["y" | "m" | "d", "y" | "m" | "d", "y" | "m" | "d"] }> = {
  "YYYY.MM.DD": { pattern: /^(\d{4})\.(\d{1,2})\.(\d{1,2})/, order: ["y", "m", "d"] },
  "YYYY-MM-DD": { pattern: /^(\d{4})-(\d{1,2})-(\d{1,2})/, order: ["y", "m", "d"] },
  "DD/MM/YYYY": { pattern: /^(\d{1,2})\/(\d{1,2})\/(\d{4})/, order: ["d", "m", "y"] },
  "MM/DD/YYYY": { pattern: /^(\d{1,2})\/(\d{1,2})\/(\d{4})/, order: ["m", "d", "y"] },
  "DD.MM.YYYY": { pattern: /^(\d{1,2})\.(\d{1,2})\.(\d{4})/, order: ["d", "m", "y"] },
};
const TIME = /^(?:[ T]+(\d{1,2}):(\d{2})(?::(\d{2})(?:[.,](\d{1,9}))?)?)?$/;

/** A wall time on a file clock (an IANA zone or one of FILE_CLOCKS) as an ISO instant. */
function onClock(wall: Temporal.PlainDateTime, clock: string): string {
  // broker:new-york-close: New York + 7 hours, so New York's wall time is 7 hours earlier.
  if (clock === "broker:new-york-close") return wall.subtract({ hours: 7 }).toZonedDateTime("America/New_York", { disambiguation: "compatible" }).toInstant().toString();
  return wall.toZonedDateTime(clock, { disambiguation: "compatible" }).toInstant().toString();
}

/** A time on the file's clock as an ISO instant; null if it doesn't read. */
export function readTime(raw: string, format: DateFormat, timeZone: string): string | null {
  const s = raw.trim();
  try {
    if (format === "ISO") {
      if (/(Z|[+-]\d{2}:?\d{2})$/i.test(s)) return Temporal.Instant.from(s).toString();
      return onClock(Temporal.PlainDateTime.from(s, { overflow: "reject" }), timeZone);
    }
    const { pattern, order } = DATE_PARTS[format];
    const date = pattern.exec(s);
    if (!date) return null;
    const time = TIME.exec(s.slice(date[0].length));
    if (!time) return null;
    const part = (p: "y" | "m" | "d") => Number(date[order.indexOf(p) + 1]);
    const fraction = (time[4] ?? "").padEnd(9, "0");
    const wall = Temporal.PlainDateTime.from(
      {
        year: part("y"),
        month: part("m"),
        day: part("d"),
        hour: Number(time[1] ?? 0),
        minute: Number(time[2] ?? 0),
        second: Number(time[3] ?? 0),
        millisecond: Number(fraction.slice(0, 3)),
        microsecond: Number(fraction.slice(3, 6)),
        nanosecond: Number(fraction.slice(6, 9)),
      },
      { overflow: "reject" },
    );
    return onClock(wall, timeZone);
  } catch {
    return null;
  }
}

/** buy/sell or long/short; anything else (balance, deposit, credit, "buy limit" orders) is not a trade. */
function readSide(raw: string): "buy" | "sell" | null {
  const s = raw.trim().toLowerCase();
  if (s === "buy" || s === "long") return "buy";
  if (s === "sell" || s === "short") return "sell";
  return null;
}

class RowProblem extends Error {
  constructor(
    readonly code: string,
    detail: string,
  ) {
    super(detail);
  }
}

const fits = (value: string, column: "price" | "quantity" | "fee", signed = false) => decimalPattern(column, signed).test(value);
/** Never "-0". */
const plain = (d: Decimal) => (d.isZero() ? "0" : d.toFixed());

/**
 * The file's delimiter: whichever of comma, semicolon and tab is most common in its first lines. Not
 * all three at once: a file split on semicolons often has commas as its decimal point.
 */
export function delimiterOf(text: string): string {
  const head = text.split(/\r?\n/, 10).join("\n");
  const count = (d: string) => head.split(d).length - 1;
  return [",", ";", "\t"].reduce((best, d) => (count(d) > count(best) ? d : best));
}

/** Fields read as numbers. */
const NUMBER_FIELDS = ["entryPrice", "exitPrice", "size", "stopPrice", "targetPrice", "commission", "swap", "taxes", "pnl"] as const satisfies readonly ImportField[];

/**
 * Whether a file whose mapping doesn't say writes decimal commas: only a semicolon-separated file can
 * (a comma-separated one would split them), and it does when its number cells read like "1,10000".
 */
export function decimalCommaOf(delimiter: string, numberCells: readonly string[]): boolean {
  return delimiter === ";" && numberCells.some((c) => /^[+\-−]?\d+,\d+(\s*[A-Za-z]+)?$/.test(c.trim()));
}

/** Reads every row of a file with a mapping. Row problems are listed, not thrown; a file that can't be read throws FileError. */
export function readTrades(content: Uint8Array | string, mapping: ImportMapping): ReadResult {
  const missing = missingColumns(mapping);
  if (missing.length > 0) throw new FileError("mapping_incomplete", `No column for ${missing.join(", ")}`);
  if (mapping.timeZone == null) throw new FileError("timezone_required", "No time zone for the file");
  let records: { record: string[]; info: { lines: number } }[];
  let delimiter: string;
  try {
    const text = typeof content === "string" ? content : Buffer.from(content).toString("utf8");
    delimiter = delimiterOf(text);
    records = parse(text, {
      bom: true,
      delimiter,
      relax_column_count: true,
      relax_quotes: true,
      skip_empty_lines: true,
      skip_records_with_empty_values: true,
      info: true,
    }) as unknown as { record: string[]; info: { lines: number } }[];
  } catch (error) {
    throw new FileError("unreadable_file", `Not a readable CSV: ${(error as Error).message}`);
  }
  let columns: Partial<Record<ImportField, number>> | null = null;
  let start = 0;
  for (; start < Math.min(records.length, HEADER_SEARCH_ROWS) && !columns; start++) columns = locate(records[start]!.record, mapping.columns);
  if (!columns) throw new FileError("header_not_found", "No header row with the mapped columns");
  const at = columns;
  const data = records.slice(start);
  const cellOf = (record: string[], f: ImportField) => (at[f] == null ? "" : (record[at[f]] ?? "").trim());
  const resolved: ImportMapping = {
    ...mapping,
    decimalComma: mapping.decimalComma ?? decimalCommaOf(delimiter, data.slice(0, 200).flatMap(({ record }) => NUMBER_FIELDS.map((f) => cellOf(record, f)))),
  };

  const trades: ParsedTrade[] = [];
  const errors: RowError[] = [];
  /** Rows without a broker id that are the same trade as one before them: their ordinal among those. */
  const sameFacts = new Map<string, number>();
  let rows = 0;
  for (const { record, info } of data) {
    const row = info.lines;
    const cell = (f: ImportField) => cellOf(record, f);
    // Statements mix in deposits, balance lines, pending orders and totals: not trades, so not counted.
    const side = readSide(cell("direction"));
    if (side == null) continue;
    rows++;
    if (rows > MAX_IMPORT_ROWS) throw new FileError("too_many_rows", `Over ${MAX_IMPORT_ROWS} rows`);
    try {
      const trade = readRow(row, side, cell, resolved);
      if (trade.externalId.startsWith("row:")) {
        // Two fills alike in every column are two trades: the second is known by its ordinal too, so
        // both import, and importing the file again finds both.
        const n = (sameFacts.get(trade.externalId) ?? 0) + 1;
        sameFacts.set(trade.externalId, n);
        if (n > 1) trade.externalId = `${trade.externalId}:${n}`;
      }
      trades.push(trade);
    } catch (error) {
      if (!(error instanceof RowProblem)) throw error;
      errors.push({ row, code: error.code, detail: error.message });
    }
  }
  return { trades, errors, rows, decimalComma: resolved.decimalComma! };
}

function readRow(row: number, side: "buy" | "sell", cell: (f: ImportField) => string, mapping: ImportMapping): ParsedTrade {
  const number = (f: ImportField, required: boolean): string | null => {
    const raw = cell(f);
    if (raw === "" || raw === "--" || raw === "-") {
      if (required) throw new RowProblem("missing_value", `No ${f}`);
      return null;
    }
    const value = readNumber(raw, mapping.decimalComma!);
    if (value == null) throw new RowProblem("bad_number", `${f} "${quoteCell(raw)}" is not a number`);
    return value;
  };
  const time = (f: ImportField): string | null => {
    const raw = cell(f);
    if (raw === "" || raw === "--" || raw === "-") return null;
    const value = readTime(raw, mapping.dateFormat, mapping.timeZone!);
    if (value == null) throw new RowProblem("bad_date", `${f} "${quoteCell(raw)}" is not a ${mapping.dateFormat} time`);
    return value;
  };
  const positive = (f: ImportField, value: string, column: "price" | "quantity") => {
    if (dec(value).lte(0)) throw new RowProblem("bad_number", `${f} must be above 0`);
    if (!fits(value, column)) throw new RowProblem("bad_number", `${f} ${quoteCell(value)} has too many digits`);
    return value;
  };

  const rawSymbol = cell("symbol");
  if (rawSymbol === "") throw new RowProblem("missing_value", "No symbol");
  const normalized = normalizeSymbol(rawSymbol);
  const symbol = mapping.symbols[normalized] ?? normalized;
  const long = mapping.directionOf === "opening" ? side === "buy" : side === "sell";

  const closedAt = time("closedAt");
  // Open positions (Binance writes "--" for a close time) are left out until they close.
  if (closedAt == null) throw new RowProblem("still_open", "Not closed");
  const openedAt = mapping.columns.openedAt ? time("openedAt") : closedAt;
  if (openedAt == null) throw new RowProblem("missing_value", "No openedAt");
  if (Date.parse(openedAt) > Date.parse(closedAt)) throw new RowProblem("bad_date", "Closed before it opened");

  const entryPrice = positive("entryPrice", number("entryPrice", true)!, "price");
  const exitPrice = positive("exitPrice", number("exitPrice", true)!, "price");
  const size = positive("size", number("size", true)!, "quantity");
  // A stop of 0 is "none". A stop on the winning side (trailed into profit) or at the entry can't
  // measure risk; the file only has the last stop, so it is kept only when it still could.
  const stop = number("stopPrice", false);
  const stopPrice =
    stop != null && dec(stop).gt(0) && fits(stop, "price") && (long ? dec(stop).lt(entryPrice) : dec(stop).gt(entryPrice)) ? stop : null;
  const target = number("targetPrice", false);
  const targetPrice = target != null && dec(target).gt(0) && fits(target, "price") ? target : null;

  // Our commission is a positive cost and swap is signed negative-paid.
  const paid = (value: string | null): Decimal => (value == null ? dec("0") : mapping.feesPaidAre === "negative" ? dec(value).neg() : dec(value));
  const commission = paid(number("commission", false)).plus(paid(number("taxes", false)));
  const swapFunding = paid(number("swap", false)).neg();
  if (!fits(plain(commission), "fee", true) || !fits(plain(swapFunding), "fee", true)) throw new RowProblem("bad_number", "Fees have too many digits");
  const pnl = number("pnl", false);
  const brokerPnl = pnl == null ? null : roundMoney(mapping.pnlIncludesFees ? dec(pnl) : dec(pnl).minus(commission).plus(swapFunding)).toFixed(2);

  const ownId = cell("externalId");
  if (ownId.length > MAX_EXTERNAL_ID) throw new RowProblem("bad_external_id", `Id longer than ${MAX_EXTERNAL_ID} characters`);
  const externalId =
    ownId ||
    // No id in the file (Bybit, Binance): the trade's own facts, so importing the same file again finds it.
    `row:${createHash("sha256").update([symbol, long ? "long" : "short", openedAt, closedAt, entryPrice, exitPrice, size].join("|")).digest("hex").slice(0, 32)}`;

  return {
    row,
    externalId,
    symbol,
    direction: long ? "long" : "short",
    openedAt,
    closedAt,
    entryPrice,
    exitPrice,
    size,
    sizeUnit: unitOf(cell("size")),
    stopPrice,
    targetPrice,
    commission: plain(commission),
    swapFunding: plain(swapFunding),
    brokerPnl,
  };
}

// ── Against the instrument ──────────────────────────────────────────────────────────────────────────

/** The instrument's specs a row is checked against. */
export interface InstrumentSpecs {
  symbol: string;
  pricePrecision: number;
  sizeStep: string;
  contractSize: string;
}

/** Decimals a price may have beyond the instrument's own precision (brokers quoting a digit or two more). */
export const EXTRA_PRICE_DECIMALS = 2;
/** A price this many times above or below the instrument's reference price is a misread number. */
export const PRICE_FACTOR = 20;

/**
 * A parsed row checked against its instrument: the size turned into lots (mapping.sizeIn) and a whole
 * number of size steps, and both prices plausible: no more decimals than the instrument quotes plus
 * EXTRA_PRICE_DECIMALS, and, when a reference price is known (the user's latest trade of the
 * instrument, or the day's exchange rate for a currency pair), within PRICE_FACTOR of it. A number read
 * with the wrong decimal separator is off by 100 or more, so it fails here rather than importing.
 */
export function fitToInstrument(
  t: Pick<ParsedTrade, "entryPrice" | "exitPrice" | "size" | "sizeUnit">,
  specs: InstrumentSpecs,
  reference: string | null,
  sizeIn: SizeIn,
): { size: string } | Omit<RowError, "row"> {
  for (const [field, price] of [
    ["entryPrice", t.entryPrice],
    ["exitPrice", t.exitPrice],
  ] as const) {
    const p = dec(price);
    if (p.decimalPlaces() > specs.pricePrecision + EXTRA_PRICE_DECIMALS) {
      return { code: "implausible_price", detail: `${field} ${quoteCell(price)} has more decimals than ${specs.symbol} is quoted in` };
    }
    if (reference != null && dec(reference).gt(0)) {
      const r = dec(reference);
      if (p.gt(r.times(PRICE_FACTOR)) || p.lt(r.div(PRICE_FACTOR))) {
        return { code: "implausible_price", detail: `${field} ${quoteCell(price)} is far from ${specs.symbol}'s ${r.toFixed()}` };
      }
    }
  }
  const raw = dec(t.size);
  const contract = dec(specs.contractSize);
  const unit = sizeIn !== "auto" ? sizeIn : (t.sizeUnit ?? (contract.gte(1000) && raw.gte(1000) ? "units" : "lots"));
  const lots = unit === "units" ? raw.div(contract) : raw;
  if (!lots.mod(specs.sizeStep).isZero() || !fits(plain(lots), "quantity")) {
    return { code: "bad_size", detail: `Size ${quoteCell(plain(lots))} lots is not a multiple of ${dec(specs.sizeStep).toFixed()}` };
  }
  return { size: plain(lots) };
}
