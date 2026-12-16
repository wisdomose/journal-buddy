import { parse } from "csv-parse/sync";
import { Temporal } from "temporal-polyfill";
import { v7 as uuidv7 } from "uuid";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { MAX_SNAPSHOT_POINTS, ReportsService, thin } from "../src/reports/reports.service.js";
import { type Client, client, signUpAndSignIn, startHarness, type Harness } from "./harness.js";

/**
 * Reports, their CSV export and the monthly job. EURUSD, 1 lot, 10-pip stop: 1R = $100.
 *
 *   Lagos user   15 Nov 09:00Z  +2.00R  notes with a comma, quotes, a new line; and "=1+1"
 *                30 Nov 23:30Z  −1.00R  (1 Dec in Lagos)
 *   UTC user     30 Nov 23:30Z  −1.00R  (30 Nov in UTC)
 */
let h: Harness;
let lagos: Client;
let lagosToken: string;
let utc: Client;
let off: Client;
let lagosAccount: string;
let eurusd: string;
const ids: Record<string, string> = {};

let stamp = 0;
const nextStamp = () => new Date(Date.UTC(2026, 11, 14) + ++stamp * 1000).toISOString();

async function journal(c: Client, timezone: string, monthlyReports = true, name = "Main") {
  const settings = (await c.get("/settings")).body;
  expect((await c.put("/settings", { timezone, displayUnit: settings.displayUnit, baseCurrency: "USD", monthlyReports })).status).toBe(200);
  return (await c.post("/accounts", { name, accountCurrency: "USD", startingBalance: "10000" })).body.id as string;
}

async function put(c: Client, accountId: string, openedAt: string, exit: string, notes: string | null = null) {
  const id = uuidv7();
  const res = await c.put(`/trades/${id}`, {
    accountId,
    instrumentId: eurusd,
    direction: "long",
    entryPrice: "1.10000",
    stopPrice: "1.09900",
    size: "1.00",
    riskMode: "amount",
    riskValue: "100",
    commission: "3.5",
    openedAt,
    exits: [{ id: uuidv7(), price: exit, size: "1.00", at: new Date(Date.parse(openedAt) + 1200_000).toISOString() }],
    notes,
    clientUpdatedAt: nextStamp(),
  });
  expect(res.status, JSON.stringify(res.body)).toBe(201);
  return id;
}

beforeAll(async () => {
  h = await startHarness();
  lagosToken = await signUpAndSignIn(h, "reporter@example.com");
  lagos = client(h, lagosToken);
  utc = client(h, await signUpAndSignIn(h, "reporter-utc@example.com"));
  off = client(h, await signUpAndSignIn(h, "reporter-off@example.com"));
  eurusd = ((await lagos.get("/instruments")).body as any[]).find((i) => i.symbol === "EURUSD").id;
  lagosAccount = await journal(lagos, "Africa/Lagos", true, "Main, Raw");
  const utcAccount = await journal(utc, "UTC");
  const offAccount = await journal(off, "UTC", false);
  ids.notes = await put(lagos, lagosAccount, "2026-11-15T09:00:00.000Z", "1.10200", 'He said "wait", then\nentered');
  ids.formula = await put(lagos, lagosAccount, "2026-11-16T09:00:00.000Z", "1.10100", "=1+1");
  ids.late = await put(lagos, lagosAccount, "2026-11-30T23:30:00.000Z", "1.09900");
  await put(utc, utcAccount, "2026-11-30T23:30:00.000Z", "1.09900");
  await put(off, offAccount, "2026-11-30T09:00:00.000Z", "1.09900");
});
afterAll(async () => {
  await h?.close();
});

describe("/reports", () => {
  let report: any;

  it("snapshots a period in the user's zone", async () => {
    const res = await lagos.post("/reports", { name: "November", periodStart: "2026-11-01", periodEnd: "2026-11-30" });
    expect(res.status, JSON.stringify(res.body)).toBe(201);
    report = res.body;
    // The 23:30Z trade is 1 December in Lagos.
    expect(report).toMatchObject({ name: "November", auto: false, accountIds: [], headline: { trades: 2, winRate: "100.0", net: { r: "3.00", money: "293.00" } } });
    expect(report.snapshot.tradesTotal).toBe(2);
    expect(report.snapshot.trades.map((t: any) => t.id)).toEqual([ids.notes, ids.formula]);
    expect(report.snapshot.summary).toMatchObject({ trades: 2, net: { r: "3.00" } });
    expect(report.snapshot.days.map((d: any) => [d.date, d.trades, d.net.r])).toEqual([
      ["2026-11-15", 1, "2.00"],
      ["2026-11-16", 1, "1.00"],
    ]);
    expect(report.snapshot.accounts).toEqual([{ id: lagosAccount, name: "Main, Raw", currency: "USD" }]);
  });

  it("keeps its numbers when a trade changes later", async () => {
    await lagos.del(`/trades/${ids.formula}`);
    const res = (await lagos.get(`/reports/${report.id}`)).body;
    expect(res.headline.net.r).toBe("3.00");
  });

  it("leaves out the sections asked to", async () => {
    const res = (await lagos.post("/reports", { name: "Short", periodStart: "2026-11-01", periodEnd: "2026-11-30", include: { trades: false } })).body;
    expect(res.include).toEqual({ breakdowns: true, mistakes: true, days: true, trades: false });
    expect(res.snapshot.trades).toEqual([]);
    // One November trade is left (the other was deleted above).
    expect(res.snapshot.days).toHaveLength(1);
    expect(res.snapshot.mistakes).not.toBeNull();
    // The CSV still has every trade.
    expect(res.snapshot.tradesTotal).toBe(1);
    const csv = parse((await lagos.get(`/reports/${res.id}/export.csv`)).body as string, { bom: true });
    expect(csv.map((r: string[]) => r[0])).toEqual(["id", ids.notes]);
    expect((await lagos.del(`/reports/${res.id}`)).status).toBe(204);
  });

  it("lists, isolates and refuses bad input", async () => {
    expect((await lagos.get("/reports")).body.items.map((r: any) => r.id)).toEqual([report.id]);
    expect((await utc.get(`/reports/${report.id}`)).status).toBe(404);
    expect((await utc.get(`/reports/${report.id}/export.csv`)).status).toBe(404);
    expect((await utc.del(`/reports/${report.id}`)).status).toBe(404);
    expect((await lagos.post("/reports", { name: "Back", periodStart: "2026-11-30", periodEnd: "2026-11-01" })).body.code).toBe("bad_period");
    expect((await lagos.post("/reports", { name: "X", periodStart: "2026-11-01", periodEnd: "2026-11-30", accountIds: [uuidv7()] })).body.code).toBe("unknown_account");
  });

  it("exports CSV with every field, escaped, numbers as stored", async () => {
    const res = await lagos.get(`/reports/${report.id}/export.csv`);
    expect(res.status).toBe(200);
    expect(res.headers.get("content-type")).toBe("text/csv; charset=utf-8");
    expect(res.headers.get("content-disposition")).toContain('filename="November.csv"');
    const text = res.body as string;
    // A byte order mark first, so a spreadsheet reads it as UTF-8 (fetch's text() drops it, so the bytes).
    const raw = await fetch(h.url(`/api/v1/reports/${report.id}/export.csv`), { headers: { authorization: `Bearer ${lagosToken}` } });
    expect([...new Uint8Array(await raw.arrayBuffer()).slice(0, 4)]).toEqual([0xef, 0xbb, 0xbf, 0x69]);
    expect(text).toContain('"He said ""wait"", then\nentered"');
    expect(text).toContain('"Main, Raw"');
    const rows: string[][] = parse(text, { bom: true });
    const header = rows[0]!;
    // The deleted trade is gone; the other is there with its stored values.
    expect(rows).toHaveLength(2);
    const row = Object.fromEntries(header.map((k, i) => [k, rows[1]![i]]));
    expect(row).toMatchObject({
      id: ids.notes,
      account: "Main, Raw",
      instrument: "EURUSD",
      direction: "long",
      opened_at: "2026-11-15T09:00:00.000Z",
      trading_day: "2026-11-15",
      entry_price: "1.1000000000",
      commission: "3.50000000",
      net_pnl: "196.50",
      realized_r: "2.00",
      notes: 'He said "wait", then\nentered',
      source: "manual",
    });
  });

  it("writes a formula-looking text as text", async () => {
    const r = (await lagos.post("/reports", { name: "Formula", periodStart: "2026-11-15", periodEnd: "2026-11-15" })).body;
    const id = await put(lagos, lagosAccount, "2026-11-15T10:00:00.000Z", "1.10100", "=HYPERLINK(1)");
    expect(id).toBeDefined();
    const again = (await lagos.post("/reports", { name: "Formula 2", periodStart: "2026-11-15", periodEnd: "2026-11-15" })).body;
    const csv = (await lagos.get(`/reports/${again.id}/export.csv`)).body as string;
    expect(csv).toContain("'=HYPERLINK(1)");
    expect((await lagos.del(`/reports/${r.id}`)).status).toBe(204);
    expect((await lagos.get(`/reports/${r.id}`)).status).toBe(404);
  });
});

describe("monthly reports", () => {
  it("makes last month's report on the 1st in each user's zone, once", async () => {
    const service = h.app.get(ReportsService);
    // 23:30 UTC on 30 November: already 1 December in Lagos, still November in UTC.
    await service.createMonthly(Temporal.Instant.from("2026-11-30T23:30:00Z"));
    const auto = async (c: Client) => ((await c.get("/reports")).body.items as any[]).filter((r) => r.auto);
    const made = await auto(lagos);
    expect(made.map((r) => [r.name, r.periodStart, r.periodEnd, r.headline.trades])).toEqual([["November 2026", "2026-11-01", "2026-11-30", 2]]);
    // UTC's last month is October, which has no trades: nothing.
    expect(await auto(utc)).toEqual([]);

    // An hour later it is 1 December in UTC; Lagos already has its report.
    await service.createMonthly(Temporal.Instant.from("2026-12-01T00:30:00Z"));
    await service.createMonthly(Temporal.Instant.from("2026-12-01T01:30:00Z"));
    expect((await auto(lagos)).map((r) => r.id)).toEqual(made.map((r) => r.id));
    expect((await auto(utc)).map((r) => [r.name, r.headline.trades, r.headline.net.r])).toEqual([["November 2026", 1, "-1.00"]]);
    // Monthly reports off: none.
    expect(await auto(off)).toEqual([]);
  });
});

describe("bounded snapshots and the clock change (14)", () => {
  it("thins a long curve to its limit, keeping the last point", () => {
    const points = Array.from({ length: 1234 }, (_, i) => i);
    const thinned = thin(points, MAX_SNAPSHOT_POINTS);
    expect(thinned).toHaveLength(MAX_SNAPSHOT_POINTS);
    expect(thinned[thinned.length - 1]).toBe(1233);
    expect(thin([1, 2, 3], MAX_SNAPSHOT_POINTS)).toEqual([1, 2, 3]);
  });

  it("makes October's report at midnight New York time on the day the clocks go back", async () => {
    const ny = client(h, await signUpAndSignIn(h, "reporter-ny@example.com"));
    const account = await journal(ny, "America/New_York");
    // 31 October 23:30 New York (EDT, UTC−4).
    await put(ny, account, "2026-11-01T03:30:00.000Z", "1.10100");
    const service = h.app.get(ReportsService);
    const auto = async () => ((await ny.get("/reports")).body.items as any[]).filter((r) => r.auto);
    // 23:59 on 31 October in New York: still October, so September's (no trades): nothing.
    await service.createMonthly(Temporal.Instant.from("2026-11-01T03:59:00Z"));
    expect(await auto()).toEqual([]);
    // 00:30 on 1 November, still EDT (the clocks go back at 02:00): October's report.
    await service.createMonthly(Temporal.Instant.from("2026-11-01T04:30:00Z"));
    // 01:30 twice (EDT, then EST) and later that day: still the one.
    await service.createMonthly(Temporal.Instant.from("2026-11-01T05:30:00Z"));
    await service.createMonthly(Temporal.Instant.from("2026-11-01T06:30:00Z"));
    expect((await auto()).map((r) => [r.name, r.periodStart, r.periodEnd, r.headline.trades])).toEqual([["October 2026", "2026-10-01", "2026-10-31", 1]]);
  });
});
