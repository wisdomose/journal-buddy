import { readFileSync } from "node:fs";
import { getQueueToken } from "@nestjs/bullmq";
import type { Queue } from "bullmq";
import { and, eq, isNull } from "drizzle-orm";
import { Temporal } from "temporal-polyfill";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { DATABASE, type Database } from "../src/db/client.js";
import { fxRates, importJobs, syncRuns, trades } from "../src/db/schema/index.js";
import { IMPORT_JOB, IMPORTS_QUEUE, ImportsService } from "../src/imports/imports.service.js";
import {
  decimalCommaOf,
  fitToInstrument,
  mappingFor,
  normalizeSymbol,
  readNumber,
  readTime,
  readTrades,
  wildcardMatch,
} from "../src/imports/presets.js";
import { ObjectStorage } from "../src/storage/object-storage.js";
import { TradesService } from "../src/trades/trades.service.js";
import { type Client, client, FrankfurterStub, signUpAndSignIn, startHarness, type Harness } from "./harness.js";

/**
 * CSV import end to end: create, upload to S3 (s3mock), start, the BullMQ job, then the trades as
 * PUT /trades would have written them. One fixture per preset under test/fixtures/imports.
 */
const fixture = (name: string) => readFileSync(new URL(`./fixtures/imports/${name}`, import.meta.url));

// Old dates aren't stored: the import fetches them. EUR→USD 1.1, EUR→JPY 125, so 1 JPY = 0.0088 USD.
const stub = new FrankfurterStub();
stub.rates = (q) => {
  const rows: unknown[] = [];
  for (let d = Temporal.PlainDate.from(q.get("from")!); Temporal.PlainDate.compare(d, Temporal.PlainDate.from(q.get("to")!)) <= 0; d = d.add({ days: 1 })) {
    for (const quote of q.get("quotes")!.split(",")) {
      const rate = { USD: 1.1, JPY: 125, GBP: 0.85, USDT: 1.1 }[quote];
      if (rate) rows.push({ date: d.toString(), base: q.get("base"), quote, rate });
    }
  }
  return rows;
};

let h: Harness;
let db: Database;
let a: Client;
let b: Client;
let usd: string;
let usdt: string;

/** Creates an import and uploads its file, without starting it; the import's id. */
async function uploaded(c: Client, accountId: string, preset: string, file: string | Buffer, mapping?: unknown): Promise<string> {
  const body = typeof file === "string" ? fixture(file) : file;
  const created = await c.post("/imports", { accountId, preset, bytes: body.length, fileName: typeof file === "string" ? file : "file.csv", ...(mapping ? { mapping } : {}) });
  expect(created.status, JSON.stringify(created.body)).toBe(201);
  const upload = await fetch(created.body.uploadUrl, { method: "PUT", headers: { "content-type": "text/csv" }, body });
  expect(upload.status).toBe(200);
  return created.body.import.id;
}

async function finished(c: Client, id: string) {
  for (let i = 0; i < 100; i++) {
    const res = await c.get(`/imports/${id}`);
    if (res.body.status === "succeeded" || res.body.status === "failed") return res.body;
    await new Promise((r) => setTimeout(r, 100));
  }
  throw new Error("Import did not finish");
}

async function importFile(c: Client, accountId: string, preset: string, file: string | Buffer, mapping?: unknown) {
  const id = await uploaded(c, accountId, preset, file, mapping);
  expect((await c.post(`/imports/${id}/start`)).status).toBe(202);
  return finished(c, id);
}

async function newAccount(c: Client, name: string, accountCurrency = "USD") {
  return (await c.post("/accounts", { name, accountCurrency, startingBalance: "10000" })).body.id as string;
}

const imported = (accountId: string, externalId: string) =>
  db
    .select()
    .from(trades)
    .where(and(eq(trades.accountId, accountId), eq(trades.externalId, externalId)))
    .then((r) => r[0]!);

beforeAll(async () => {
  h = await startHarness({ frankfurter: stub });
  db = h.app.get<Database>(DATABASE);
  const rows = [];
  for (let d = 1; d <= 14; d++) {
    const date = `2026-12-${String(d).padStart(2, "0")}`;
    rows.push({ date, base: "EUR", quote: "USD", rate: "1.1" }, { date, base: "EUR", quote: "GBP", rate: "0.85" }, { date, base: "EUR", quote: "USDT", rate: "1.1" });
  }
  await db.insert(fxRates).values(rows).onConflictDoNothing();
  a = client(h, await signUpAndSignIn(h, "importer@example.com"));
  b = client(h, await signUpAndSignIn(h, "other-importer@example.com"));
  const settings = (await a.get("/settings")).body;
  await a.put("/settings", { timezone: "UTC", displayUnit: settings.displayUnit, baseCurrency: "USD" });
  usd = (await a.post("/accounts", { name: "FX", accountCurrency: "USD", startingBalance: "10000" })).body.id;
  usdt = (await a.post("/accounts", { name: "Crypto", accountCurrency: "USDT", startingBalance: "10000" })).body.id;
});
afterAll(async () => {
  await h?.close();
});

describe("reading files", () => {
  it("numbers, times and symbols as brokers write them", () => {
    expect(readNumber("1,234.50", false)).toBe("1234.5");
    expect(readNumber("1.234,50", true)).toBe("1234.5");
    expect(readNumber("0.10 Lots", false)).toBe("0.1");
    expect(readNumber("−3.00", false)).toBe("-3");
    expect(readNumber("$ 12", false)).toBe("12");
    expect(readNumber("-0.00", false)).toBe("0");
    expect(readNumber("abc", false)).toBeNull();
    expect(readTime("2026.12.01 10:30", "YYYY.MM.DD", "Europe/Athens")).toBe("2026-12-01T08:30:00Z");
    expect(readTime("01/12/2026 09:00:00.123", "DD/MM/YYYY", "UTC")).toBe("2026-12-01T09:00:00.123Z");
    expect(readTime("12/01/2026", "MM/DD/YYYY", "UTC")).toBe("2026-12-01T00:00:00Z");
    expect(readTime("2026-12-08T09:00:00+01:00", "ISO", "UTC")).toBe("2026-12-08T08:00:00Z");
    expect(readTime("2026-02-30 10:00", "YYYY-MM-DD", "UTC")).toBeNull();
    expect(normalizeSymbol("eur/usd.pro")).toBe("EURUSD");
    expect(normalizeSymbol("BTCUSDT Perpetual")).toBe("BTCUSDT");
  });

  it("finds the header below a title block and skips non-trade rows", () => {
    const result = readTrades(fixture("mt4.csv"), mappingFor("mt4", { timeZone: "Europe/Athens" }));
    expect(result.rows).toBe(4);
    expect(result.trades.map((t) => [t.row, t.externalId, t.symbol, t.direction, t.openedAt, t.stopPrice, t.commission, t.swapFunding, t.brokerPnl])).toEqual([
      [3, "1001", "EURUSD", "long", "2026-12-01T08:30:00Z", "1.099", "7", "-1.5", "191.50"],
      [4, "1002", "GBPUSD", "short", "2026-12-02T08:00:00Z", null, "3.5", "0", "-103.50"],
      [7, "1005", "USDXYZ", "long", "2026-12-03T07:00:00Z", null, "0", "0", "10.00"],
    ]);
    expect(result.errors).toEqual([{ row: 8, code: "bad_date", detail: "Closed before it opened" }]);
  });

  it("refuses a file without the mapped header", () => {
    expect(() => readTrades("a,b\n1,2\n", mappingFor("mt5", { timeZone: "UTC" }))).toThrow("No header row");
  });
});

describe("/imports", () => {
  it("MT4: imports trades, lists bad rows, and finds them again as duplicates", async () => {
    const result = await importFile(a, usd, "mt4", "mt4.csv", { timeZone: "Europe/Athens" });
    expect(result, JSON.stringify(result.errors)).toMatchObject({ status: "succeeded", preset: "mt4", fileName: "mt4.csv", rows: 4, imported: 2, duplicates: 0, failed: 2, error: null });
    expect(result.errors).toEqual([
      { row: 7, code: "unknown_instrument", detail: "No instrument USDXYZ" },
      { row: 8, code: "bad_date", detail: "Closed before it opened" },
    ]);
    const t = await imported(usd, "1001");
    // The broker's P&L wins: 200 profit − 7 commission − 1.50 swap.
    expect(t).toMatchObject({ source: "mt4", direction: "long", grossPnl: "200.00", brokerPnl: "191.50", netPnl: "191.50", realizedR: "2.00", commission: "7.00000000" });
    expect(t.openedAt.toISOString()).toBe("2026-12-01T08:30:00.000Z");
    // No stop: no risk and no R; the result is the money.
    const noStop = await imported(usd, "1002");
    expect(noStop).toMatchObject({ stopPrice: null, stopPriceInitial: null, realizedR: null, riskAmount: null, netPnl: "-103.50" });
    const listed = (await a.get(`/trades/${noStop.id}`)).body;
    expect(listed).toMatchObject({ result: "loss", source: "mt4", externalId: "1002", brokerPnl: "-103.50", stopPrice: null });

    const [run] = await db.select().from(syncRuns).where(eq(syncRuns.id, result.syncRunId));
    expect(run).toMatchObject({ status: "succeeded", imported: 2, skipped: 2, accountId: usd });

    const again = await importFile(a, usd, "mt4", "mt4.csv", { timeZone: "Europe/Athens" });
    expect(again).toMatchObject({ status: "succeeded", rows: 4, imported: 0, duplicates: 2, failed: 2 });
  });

  it("MT5: fetches the exchange rate of an old date", async () => {
    const result = await importFile(a, usd, "mt5", "mt5.csv", { timeZone: "UTC" });
    expect(result).toMatchObject({ status: "succeeded", imported: 2, failed: 0 });
    // 0.5 × 0.1 lot × 100,000 = 5,000 JPY × 0.0088 = 44.00 USD.
    expect(await imported(usd, "5001")).toMatchObject({ fxRateUsed: "0.0088000000000000", grossPnl: "44.00", netPnl: "43.30", realizedR: "1.00" });
    expect(stub.requests.some((u) => u.searchParams.get("from")?.startsWith("2019"))).toBe(true);
    expect(await imported(usd, "5002")).toMatchObject({ direction: "short", grossPnl: "100.00", netPnl: "99.30", realizedR: "1.00", targetPrice: "2630.0000000000" });
  });

  it("cTrader: the account currency's net column, lots with their unit", async () => {
    const result = await importFile(a, usd, "ctrader", "ctrader.csv");
    expect(result).toMatchObject({ status: "succeeded", imported: 2, failed: 0 });
    expect(await imported(usd, "7001")).toMatchObject({ source: "ctrader", size: "1.00000000", netPnl: "-56.00", commission: "6.00000000" });
    expect(await imported(usd, "7002")).toMatchObject({ direction: "short", grossPnl: "50.00", netPnl: "47.00" });
  });

  it("Bybit: the closing side, and no open time", async () => {
    const result = await importFile(a, usdt, "bybit", "bybit.csv");
    expect(result).toMatchObject({ status: "succeeded", imported: 2, failed: 0 });
    const [btc, eth] = await db.select().from(trades).where(eq(trades.accountId, usdt)).orderBy(trades.openedAt);
    expect(btc).toMatchObject({ source: "bybit", direction: "long", grossPnl: "10.00", netPnl: "9.85" });
    expect(btc!.openedAt.toISOString()).toBe("2026-12-05T12:00:00.000Z");
    expect(eth).toMatchObject({ direction: "short", grossPnl: "-50.00", netPnl: "-50.30" });
    expect(btc!.externalId).toMatch(/^row:[0-9a-f]{32}$/);
    // Known by its facts: the same file again is all duplicates.
    expect(await importFile(a, usdt, "bybit", "bybit.csv")).toMatchObject({ imported: 0, duplicates: 2 });
  });

  it("Binance: open positions are left out", async () => {
    const result = await importFile(a, usdt, "binance", "binance.csv");
    expect(result).toMatchObject({ status: "succeeded", rows: 2, imported: 1, failed: 1 });
    expect(result.errors).toEqual([{ row: 3, code: "still_open", detail: "Not closed" }]);
  });

  it("custom: its own mapping, semicolons and decimal commas", async () => {
    const mapping = {
      columns: { externalId: "id", openedAt: "when", closedAt: "closed", symbol: "pair", direction: "side", size: "qty", entryPrice: "open", exitPrice: "close", stopPrice: "sl", commission: "fee", pnl: "result" },
      dateFormat: "ISO",
      timeZone: "Africa/Lagos",
      decimalComma: true,
      feesPaidAre: "positive",
      pnlIncludesFees: true,
    };
    const result = await importFile(a, usd, "custom", "custom.csv", mapping);
    expect(result).toMatchObject({ status: "succeeded", rows: 3, imported: 1, failed: 2 });
    expect(result.mapping).toMatchObject({ dateFormat: "ISO", decimalComma: true, columns: { symbol: "pair" } });
    expect(result.errors.map((e: any) => [e.row, e.code])).toEqual([
      [3, "bad_number"],
      [4, "bad_date"],
    ]);
    expect(await imported(usd, "c1")).toMatchObject({ source: "csv", realizedR: "1.00", commission: "5.00000000", netPnl: "95.00" });
  });

  it("the dashboard shows the last import", async () => {
    expect((await a.get("/dashboard?period=month&date=2026-12-10")).body.lastSync).toMatchObject({ source: "csv", accountName: "FX" });
  });

  it("refuses an incomplete mapping, another's account, and starting before the upload", async () => {
    expect((await a.post("/imports", { accountId: usd, preset: "custom", bytes: 10, mapping: { columns: { symbol: "s" } } })).body.code).toBe("mapping_incomplete");
    expect((await b.post("/imports", { accountId: usd, preset: "mt5", bytes: 10, mapping: { timeZone: "UTC" } })).body.code).toBe("unknown_account");
    expect((await a.post("/imports", { accountId: usd, preset: "excel", bytes: 10 })).status).toBe(400);
    expect((await a.post("/imports", { accountId: usd, preset: "mt5", bytes: 11 * 1024 * 1024, mapping: { timeZone: "UTC" } })).status).toBe(400);
    const created = (await a.post("/imports", { accountId: usd, preset: "mt5", bytes: 10, mapping: { timeZone: "UTC" } })).body;
    const early = await a.post(`/imports/${created.import.id}/start`);
    expect(early.status).toBe(409);
    expect(early.body.code).toBe("not_uploaded");
    expect((await b.get(`/imports/${created.import.id}`)).status).toBe(404);
    expect((await b.post(`/imports/${created.import.id}/start`)).status).toBe(404);
  });

  it("a file that isn't the preset's fails as a whole", async () => {
    const result = await importFile(a, usd, "mt4", "bybit.csv", { timeZone: "UTC" });
    expect(result).toMatchObject({ status: "failed", error: "No header row with the mapped columns", imported: 0 });
    const [run] = await db.select().from(syncRuns).where(eq(syncRuns.id, result.syncRunId));
    expect(run).toMatchObject({ status: "failed", error: "No header row with the mapped columns" });
  });
});

// ── Review fixes ────────────────────────────────────────────────────────────────────────────────────

const EURUSD = { symbol: "EURUSD", pricePrecision: 5, sizeStep: "0.01", contractSize: "100000" };
const XAUUSD = { symbol: "XAUUSD", pricePrecision: 2, sizeStep: "0.01", contractSize: "100" };

describe("numbers are read strictly (1)", () => {
  it("a comma is a thousands separator only in thousands, else the number is refused", () => {
    expect(readNumber("1,10000", false)).toBeNull();
    expect(readNumber("1,1", false)).toBeNull();
    expect(readNumber("12,34.5", false)).toBeNull();
    expect(readNumber("1,234,567.25", false)).toBe("1234567.25");
    expect(readNumber("1.10000", true)).toBeNull();
    expect(readNumber("1.234.567,25", true)).toBe("1234567.25");
    expect(readNumber("1,10000", true)).toBe("1.1");
    expect(readNumber(",5", true)).toBe("0.5");
  });

  it("works out decimal commas in a semicolon file from its numbers", () => {
    expect(decimalCommaOf(";", ["1,10000", "abc"])).toBe(true);
    expect(decimalCommaOf(";", ["1.10000", "2"])).toBe(false);
    expect(decimalCommaOf(",", ["1,10000"])).toBe(false);
    const mapping = mappingFor("custom", {
      columns: { externalId: "id", openedAt: "when", closedAt: "closed", symbol: "pair", direction: "side", size: "qty", entryPrice: "open", exitPrice: "close" },
      dateFormat: "ISO",
    });
    const read = readTrades(fixture("semicolon-comma.csv"), mapping);
    expect(read.decimalComma).toBe(true);
    expect(read.trades.map((t) => [t.entryPrice, t.exitPrice, t.size])).toEqual([
      ["1.1", "1.101", "1"],
      ["1.101", "1.1", "0.5"],
    ]);
    // Told the file has decimal points, the same numbers are refused, not read 100 000 times too big.
    const told = readTrades(fixture("semicolon-comma.csv"), { ...mapping, decimalComma: false });
    expect(told.trades).toEqual([]);
    expect(told.errors.map((e) => e.code)).toEqual(["bad_number", "bad_number"]);
  });

  it("checks prices and sizes against the instrument", () => {
    const t = { entryPrice: "1.1", exitPrice: "1.101", size: "1", sizeUnit: null };
    expect(fitToInstrument(t, EURUSD, "1.09", "lots")).toEqual({ size: "1" });
    expect(fitToInstrument({ ...t, entryPrice: "110000", exitPrice: "110100" }, EURUSD, "1.09", "lots")).toMatchObject({ code: "implausible_price" });
    expect(fitToInstrument({ ...t, entryPrice: "1.123456789" }, EURUSD, null, "lots")).toMatchObject({ code: "implausible_price" });
    expect(fitToInstrument({ ...t, size: "0.015" }, EURUSD, null, "lots")).toMatchObject({ code: "bad_size" });
    expect(fitToInstrument({ ...t, entryPrice: "0" }, EURUSD, null, "lots")).toEqual({ size: "1" });
  });

  it("imports a semicolon file with decimal commas at the right size, not 100 000 times it", async () => {
    const account = await newAccount(a, "Semicolons");
    const result = await importFile(a, account, "custom", "semicolon-comma.csv", {
      columns: { externalId: "id", openedAt: "when", closedAt: "closed", symbol: "pair", direction: "side", size: "qty", entryPrice: "open", exitPrice: "close", commission: "fee", pnl: "result" },
      dateFormat: "ISO",
      feesPaidAre: "positive",
      pnlIncludesFees: true,
    });
    expect(result, JSON.stringify(result.errors)).toMatchObject({ status: "succeeded", imported: 2, failed: 0, mapping: { decimalComma: null } });
    expect(await imported(account, "sc1")).toMatchObject({ entryPrice: "1.1000000000", exitPrice: "1.1010000000", size: "1.00000000", netPnl: "95.00" });
    expect(await imported(account, "sc2")).toMatchObject({ size: "0.50000000", netPnl: "47.50" });
  });

  it("refuses a misread price far from the instrument's own", async () => {
    const account = await newAccount(a, "Far prices");
    const file = Buffer.from("id;when;closed;pair;side;qty;open;close\nfar1;2026-12-10T09:00:00Z;2026-12-10T10:00:00Z;EURUSD;long;1;110000;110100\n");
    const result = await importFile(a, account, "custom", file, {
      columns: { externalId: "id", openedAt: "when", closedAt: "closed", symbol: "pair", direction: "side", size: "qty", entryPrice: "open", exitPrice: "close" },
      dateFormat: "ISO",
    });
    expect(result).toMatchObject({ imported: 0, failed: 1 });
    expect(result.errors[0]).toMatchObject({ row: 2, code: "implausible_price" });
  });
});

describe("the file's clock (2)", () => {
  it("MT4 and MT5 need a time zone", async () => {
    for (const preset of ["mt4", "mt5"]) {
      const res = await a.post("/imports", { accountId: usd, preset, bytes: 10 });
      expect(res.status).toBe(400);
      expect(res.body.code).toBe("timezone_required");
    }
    expect((await a.post("/imports", { accountId: usd, preset: "mt5", bytes: 10, mapping: { timeZone: "Mars/Olympus" } })).status).toBe(400);
    expect((await a.post("/imports", { accountId: usd, preset: "mt5", bytes: 10, mapping: { timeZone: "broker:new-york-close" } })).status).toBe(201);
    expect((await a.post("/imports", { accountId: usd, preset: "mt5", bytes: 10, mapping: { timeZone: "Europe/Athens" } })).status).toBe(201);
  });

  it("broker:new-york-close is UTC+2, and UTC+3 while New York is on summer time", () => {
    expect(readTime("2026.12.01 10:30", "YYYY.MM.DD", "broker:new-york-close")).toBe("2026-12-01T08:30:00Z");
    expect(readTime("2026.07.01 10:30", "YYYY.MM.DD", "broker:new-york-close")).toBe("2026-07-01T07:30:00Z");
    // 10 March: New York has moved its clocks (8 March), Europe hasn't yet (29 March).
    expect(readTime("2026.03.10 10:30", "YYYY.MM.DD", "broker:new-york-close")).toBe("2026-03-10T07:30:00Z");
    expect(readTime("2026.03.10 10:30", "YYYY.MM.DD", "Europe/Athens")).toBe("2026-03-10T08:30:00Z");
    // The day rolls at 17:00 New York: 00:00 on the broker's clock.
    expect(readTime("2026.12.02 00:00", "YYYY.MM.DD", "broker:new-york-close")).toBe("2026-12-01T22:00:00Z");
  });

  it("imports MT5 times on the broker's clock", async () => {
    const account = await newAccount(a, "Broker clock");
    const result = await importFile(a, account, "mt5", "mt5.csv", { timeZone: "broker:new-york-close" });
    expect(result).toMatchObject({ status: "succeeded", imported: 2, mapping: { timeZone: "broker:new-york-close" } });
    expect((await imported(account, "5002")).openedAt.toISOString()).toBe("2026-12-07T07:00:00.000Z");
  });
});

describe("undo (3)", () => {
  it("deletes the import's trades and lets the file in again; a trade deleted by hand stays out", async () => {
    const account = await newAccount(a, "Undo");
    const first = await importFile(a, account, "mt4", "mt4.csv", { timeZone: "UTC" });
    expect(first).toMatchObject({ imported: 2, undoneAt: null });
    const t1001 = await imported(account, "1001");
    const t1002 = await imported(account, "1002");
    expect(t1001.importId).toBe(first.id);
    // Deleted by hand before the undo: stays deleted, keeps its id.
    expect((await a.del(`/trades/${t1002.id}`)).status).toBe(204);
    // Re-importing before the undo finds both (the deleted one too).
    expect(await importFile(a, account, "mt4", "mt4.csv", { timeZone: "UTC" })).toMatchObject({ imported: 0, duplicates: 2 });

    const undone = await a.post(`/imports/${first.id}/undo`);
    expect(undone.status).toBe(200);
    expect(undone.body.undoneAt).not.toBeNull();
    const [after] = await db.select().from(trades).where(eq(trades.id, t1001.id));
    expect(after).toMatchObject({ externalId: null });
    expect(after!.deletedAt).not.toBeNull();
    expect((await a.get(`/trades/${t1001.id}`)).status).toBe(404);
    // Twice is harmless.
    expect((await a.post(`/imports/${first.id}/undo`)).body.undoneAt).toBe(undone.body.undoneAt);

    // With another time zone: 1001 comes back; 1002, deleted by hand, doesn't.
    const again = await importFile(a, account, "mt4", "mt4.csv", { timeZone: "Europe/Athens" });
    expect(again).toMatchObject({ imported: 1, duplicates: 1 });
    expect((await imported(account, "1001")).openedAt.toISOString()).toBe("2026-12-01T08:30:00.000Z");
    const live = await db.select().from(trades).where(and(eq(trades.accountId, account), isNull(trades.deletedAt)));
    expect(live).toHaveLength(1);
  });

  it("refuses an import still running, and another user's", async () => {
    const account = await newAccount(a, "Undo refused");
    const id = await uploaded(a, account, "mt4", "mt4.csv", { timeZone: "UTC" });
    const early = await a.post(`/imports/${id}/undo`);
    expect(early.status).toBe(409);
    expect(early.body.code).toBe("import_not_finished");
    expect((await b.post(`/imports/${id}/undo`)).status).toBe(404);
  });
});

describe("stopped imports (4) and unstarted ones (5)", () => {
  let service: ImportsService;
  let tradesService: TradesService;
  beforeAll(() => {
    service = h.app.get(ImportsService);
    tradesService = h.app.get(TradesService);
  });

  /** Makes the n-th call of `method` on `target` throw once. */
  function breakOnce<T extends object>(target: T, method: keyof T, n = 1) {
    const original = (target[method] as (...args: unknown[]) => unknown).bind(target);
    let calls = 0;
    (target as any)[method] = (...args: unknown[]) => (++calls === n ? Promise.reject(new Error("crash")) : original(...args));
    return () => {
      (target as any)[method] = original;
    };
  }

  it("a crash mid-run is resumed by the next try, every trade counted once", async () => {
    const account = await newAccount(a, "Crash");
    const id = await uploaded(a, account, "mt4", "mt4.csv", { timeZone: "UTC" });
    const restore = breakOnce(tradesService, "importTrade", 2);
    await expect(service.run(id)).rejects.toThrow("crash");
    restore();
    const [mid] = await db.select().from(importJobs).where(eq(importJobs.id, id));
    expect(mid!.status).toBe("running");
    // The retry: the trade the first try wrote is this import's own, not a duplicate.
    await service.run(id);
    const done = (await a.get(`/imports/${id}`)).body;
    expect(done).toMatchObject({ status: "succeeded", imported: 2, duplicates: 0, failed: 2 });
    expect(await db.select().from(trades).where(eq(trades.importId, id))).toHaveLength(2);
    expect(await h.app.get(ObjectStorage).head(mid!.objectKey)).toBeNull();
  });

  it("a failure in finishing is retried without importing twice", async () => {
    const account = await newAccount(a, "Finish");
    const id = await uploaded(a, account, "mt4", "mt4.csv", { timeZone: "UTC" });
    const restore = breakOnce(service as any, "finish");
    await expect(service.run(id)).rejects.toThrow("crash");
    restore();
    expect((await a.get(`/imports/${id}`)).body.status).toBe("running");
    await service.run(id);
    expect((await a.get(`/imports/${id}`)).body).toMatchObject({ status: "succeeded", imported: 2, duplicates: 0 });
    expect(await db.select().from(trades).where(eq(trades.importId, id))).toHaveLength(2);
  });

  it("a job that failed before the import started is replaced by the next start", async () => {
    const account = await newAccount(a, "Before status");
    const id = await uploaded(a, account, "mt4", "mt4.csv", { timeZone: "UTC" });
    const queue = h.app.get<Queue>(getQueueToken(IMPORTS_QUEUE));
    const restore = breakOnce(service, "run");
    await queue.add(IMPORT_JOB, { importId: id }, { jobId: id, attempts: 1, removeOnFail: { count: 100 } });
    for (let i = 0; i < 100 && !(await (await queue.getJob(id))?.isFailed()); i++) await new Promise((r) => setTimeout(r, 50));
    restore();
    expect(await (await queue.getJob(id))!.isFailed()).toBe(true);
    expect((await a.get(`/imports/${id}`)).body.status).toBe("pending");
    expect((await a.post(`/imports/${id}/start`)).status).toBe(202);
    expect(await finished(a, id)).toMatchObject({ status: "succeeded", imported: 2 });
  });

  it("the sweep fails a run stuck for half an hour, counting what it wrote", async () => {
    const account = await newAccount(a, "Stuck");
    const id = await uploaded(a, account, "mt4", "mt4.csv", { timeZone: "UTC" });
    const restore = breakOnce(tradesService, "importTrade", 2);
    await expect(service.run(id)).rejects.toThrow("crash");
    restore();
    // Not yet half an hour: left alone.
    expect((await service.sweep()).failed).toBe(0);
    await db.update(importJobs).set({ startedAt: new Date(Date.now() - 31 * 60_000) }).where(eq(importJobs.id, id));
    expect((await service.sweep()).failed).toBe(1);
    expect((await a.get(`/imports/${id}`)).body).toMatchObject({ status: "failed", error: "Import stopped", imported: 1 });
  });

  it("removes imports never started after a day, with their files", async () => {
    const account = await newAccount(a, "Unstarted");
    const old = await uploaded(a, account, "mt4", "mt4.csv", { timeZone: "UTC" });
    const fresh = await uploaded(a, account, "mt4", "mt4.csv", { timeZone: "UTC" });
    const [row] = await db.update(importJobs).set({ createdAt: new Date(Date.now() - 25 * 3600_000) }).where(eq(importJobs.id, old)).returning();
    const storage = h.app.get(ObjectStorage);
    expect(await storage.head(row!.objectKey)).not.toBeNull();
    expect((await service.sweep()).removed).toBe(1);
    expect((await a.get(`/imports/${old}`)).status).toBe(404);
    expect(await storage.head(row!.objectKey)).toBeNull();
    expect((await a.get(`/imports/${fresh}`)).body.status).toBe("pending");
  });
});

describe("long cells and patterns (12, 13)", () => {
  it("refuses an id over 128 characters and quotes at most 200 characters of a bad cell", () => {
    const big = "9".repeat(5000);
    const file = `Ticket,Open Time,Type,Size,Item,Price,S / L,T / P,Close Time,Price,Commission,Taxes,Swap,Profit
${"7".repeat(5000)},2026.12.01 10:30:00,buy,1.00,EURUSD,1.10000,0,0,2026.12.01 11:30:00,1.10200,0,0,0,200.00
2,2026.12.01 10:30:00,buy,1.00,EURUSD,"1${",1".repeat(2500)}",0,0,2026.12.01 11:30:00,1.10200,0,0,0,200.00
3,2026.12.01 10:30:00,buy,1.00,EURUSD,${big},0,0,2026.12.01 11:30:00,1.10200,0,0,0,200.00
`;
    const read = readTrades(file, mappingFor("mt4", { timeZone: "UTC" }));
    expect(read.trades).toEqual([]);
    expect(read.errors.map((e) => e.code)).toEqual(["bad_external_id", "bad_number", "bad_number"]);
    for (const e of read.errors) expect(e.detail.length).toBeLessThan(260);
  });

  it("matches * patterns in linear time, and caps their number", async () => {
    expect(wildcardMatch("net (*)", "net (usd)")).toBe(true);
    expect(wildcardMatch("net (*)", "net")).toBe(false);
    expect(wildcardMatch("a*b*c", "axxbyyc")).toBe(true);
    expect(wildcardMatch("a*b*c", "axxcyyb")).toBe(false);
    expect(wildcardMatch("ab*ba", "aba")).toBe(false);
    const long = "a".repeat(200_000);
    const started = performance.now();
    expect(wildcardMatch("*a*a*b", long)).toBe(false);
    expect(performance.now() - started).toBeLessThan(200);
    const res = await a.post("/imports", { accountId: usd, preset: "custom", bytes: 10, mapping: { columns: { symbol: "*a*a*a*a*", direction: "d", closedAt: "c", entryPrice: "e", exitPrice: "x", size: "s" } } });
    expect(res.status).toBe(400);
    expect(res.body.code).toBe("mapping_invalid");
  });

  it("reads a cTrader file with a plain Net column and sizes in units", () => {
    const file = "ID,Symbol,Opening direction,Opening time,Closing time,Entry price,Closing price,Closing quantity,Swap,Commissions,Net\n9,EURUSD,Buy,01/12/2026 09:00:00,01/12/2026 10:00:00,1.10000,1.10100,100000,0,-6,94\n";
    const [t] = readTrades(file, mappingFor("ctrader", undefined)).trades;
    expect(t).toMatchObject({ size: "100000", sizeUnit: null, brokerPnl: "94.00" });
    expect(fitToInstrument(t!, EURUSD, null, "auto")).toEqual({ size: "1" });
    expect(fitToInstrument({ ...t!, size: "1", sizeUnit: "lots" }, EURUSD, null, "auto")).toEqual({ size: "1" });
    expect(fitToInstrument({ ...t!, entryPrice: "2650", exitPrice: "2660", size: "50", sizeUnit: "units" }, XAUUSD, null, "auto")).toEqual({ size: "0.5" });
  });
});

describe("identical rows (14)", () => {
  it("two fills alike in every column both import, and are both found again", async () => {
    const account = await newAccount(a, "Twins", "USDT");
    const result = await importFile(a, account, "bybit", "bybit-twins.csv");
    expect(result).toMatchObject({ status: "succeeded", rows: 2, imported: 2, duplicates: 0 });
    const ids = (await db.select().from(trades).where(eq(trades.accountId, account))).map((t) => t.externalId).sort();
    expect(ids[1]).toBe(`${ids[0]}:2`);
    expect(await importFile(a, account, "bybit", "bybit-twins.csv")).toMatchObject({ imported: 0, duplicates: 2 });
  });
});
