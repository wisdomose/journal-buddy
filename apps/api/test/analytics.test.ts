import { v7 as uuidv7 } from "uuid";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { DATABASE, type Database } from "../src/db/client.js";
import { fxRates } from "../src/db/schema/index.js";
import { TradesService } from "../src/trades/trades.service.js";
import { type Client, client, signUpAndSignIn, startHarness, type Harness } from "./harness.js";

/**
 * Dashboard, analytics, calendar and search against a small fixed journal whose numbers are worked
 * out by hand. EURUSD, 1 lot, a 10-pip stop: 1R = $100 = 10 pips, no commission, USD account and base.
 *
 *   T1  Tue 1 Dec 08:30Z  long   exit 1.10200   +2.00R  +$200  +20 pips  london   notes, followed
 *   T2  Tue 1 Dec 23:30Z  long   exit 1.09900   −1.00R  −$100  −10 pips  (none)   rule not followed
 *       (Wed 2 Dec in Lagos, UTC+1; still Tue 1 Dec in UTC)
 *   T3  Thu 3 Dec 13:30Z  short  exit 1.09850   +1.50R  +$150  +15 pips  overlap
 *   T4  Fri 4 Dec 08:00Z  long   exit 1.09950   −0.50R  −$50   −5 pips   london   "Moved stop" tag
 *
 * Net +2.00R / $200 / 20 pips; 2 wins, 2 losses, win rate 50.0; avg R 0.50, avg win 1.75, avg loss
 * −0.75; profit factor 3.5 ÷ 1.5 = 2.33; running R 2, 1, 2.5, 2 so the worst dip is −1.00; without the
 * rule-breaking T2: +3.00R / $300 / 30 pips.
 */
let h: Harness;
let a: Client;
let b: Client;
let account: string;
let accountB: string;
let setup: any;
let setupB: any;
let eurusd: string;
let mistake: string;
const ids: Record<string, string> = {};

let stamp = 0;
const nextStamp = () => new Date(Date.UTC(2026, 11, 14) + ++stamp * 1000).toISOString();

async function put(c: Client, accountId: string, s: any, over: Record<string, unknown>) {
  const { exit, closeAt, followed = true, ...rest } = over as any;
  const id = uuidv7();
  const res = await c.put(`/trades/${id}`, {
    accountId,
    instrumentId: eurusd,
    setupId: s.id,
    direction: "long",
    entryPrice: "1.10000",
    stopPrice: "1.09900",
    size: "1.00",
    exits: [{ id: uuidv7(), price: exit, size: "1.00", at: closeAt }],
    ruleChecks: s.variants[0].effectiveRules.map((r: any) => ({ setupRuleId: r.setupRuleId, variantRuleChangeId: r.variantRuleChangeId, followed })),
    clientUpdatedAt: nextStamp(),
    ...rest,
  });
  expect(res.status, JSON.stringify(res.body)).toBe(201);
  return res.body;
}

async function journal(c: Client, timezone: string) {
  const settings = (await c.get("/settings")).body;
  expect((await c.put("/settings", { timezone, displayUnit: settings.displayUnit, baseCurrency: "USD" })).status).toBe(200);
  const acc = (await c.post("/accounts", { name: "Main", accountCurrency: "USD", startingBalance: "10000" })).body.id;
  const s = (await c.post("/setups", { name: "London breakout", riskMode: "amount", riskValue: "100", rules: [{ kind: "entry", text: "Mark the Asia range" }] })).body;
  return { acc, s };
}

beforeAll(async () => {
  h = await startHarness();
  const db = h.app.get<Database>(DATABASE);
  const rows = [];
  for (let d = 1; d <= 14; d++) rows.push({ date: `2026-12-${String(d).padStart(2, "0")}`, base: "EUR", quote: "USD", rate: "1.1" });
  await db.insert(fxRates).values(rows).onConflictDoNothing();
  a = client(h, await signUpAndSignIn(h, "analyst@example.com"));
  b = client(h, await signUpAndSignIn(h, "utc@example.com"));
  eurusd = ((await a.get("/instruments")).body as any[]).find((i) => i.symbol === "EURUSD").id;
  ({ acc: account, s: setup } = await journal(a, "Africa/Lagos"));
  ({ acc: accountB, s: setupB } = await journal(b, "UTC"));
  mistake = (await a.post("/tags", { kind: "mistake", name: "Moved stop" })).body.id;

  const t1 = await put(a, account, setup, { openedAt: "2026-12-01T08:30:00.000Z", exit: "1.10200", closeAt: "2026-12-01T09:30:00.000Z", notes: "Patient retest of the range" });
  const t2 = await put(a, account, setup, { openedAt: "2026-12-01T23:30:00.000Z", exit: "1.09900", closeAt: "2026-12-01T23:50:00.000Z", followed: false });
  const t3 = await put(a, account, setup, {
    openedAt: "2026-12-03T13:30:00.000Z",
    direction: "short",
    stopPrice: "1.10100",
    exit: "1.09850",
    closeAt: "2026-12-03T14:30:00.000Z",
  });
  const t4 = await put(a, account, setup, { openedAt: "2026-12-04T08:00:00.000Z", exit: "1.09950", closeAt: "2026-12-04T09:00:00.000Z", tagIds: [mistake] });
  Object.assign(ids, { t1: t1.id, t2: t2.id, t3: t3.id, t4: t4.id });
  expect([t1, t2, t3, t4].map((t) => [t.realizedR, t.netPnl, t.session, t.tradingDay])).toEqual([
    ["2.00", "200.00", "london", "2026-12-01"],
    ["-1.00", "-100.00", null, "2026-12-02"],
    ["1.50", "150.00", "overlap", "2026-12-03"],
    ["-0.50", "-50.00", "london", "2026-12-04"],
  ]);
  expect(t2.ruleBreaks).toEqual(["unchecked_rule"]);

  // The UTC user: the same two December 1st trades; both are Tue 1 Dec on a UTC clock.
  await put(b, accountB, setupB, { openedAt: "2026-12-01T08:30:00.000Z", exit: "1.10200", closeAt: "2026-12-01T09:30:00.000Z" });
  await put(b, accountB, setupB, { openedAt: "2026-12-01T23:30:00.000Z", exit: "1.09900", closeAt: "2026-12-01T23:50:00.000Z" });
});
afterAll(async () => {
  await h?.close();
});

describe("GET /analytics/summary", () => {
  it("adds up the journal", async () => {
    const res = await a.get("/analytics/summary");
    expect(res.status).toBe(200);
    expect(res.body).toMatchObject({
      units: { currency: "USD" },
      period: { from: null, to: null },
      trades: 4,
      openTrades: 0,
      wins: 2,
      losses: 2,
      breakeven: 0,
      winRate: "50.0",
      avgR: "0.50",
      avgWinR: "1.75",
      avgLossR: "-0.75",
      profitFactor: "2.33",
      expectancy: { r: "0.50", money: "50.00", pips: "5.0" },
      net: { r: "2.00", money: "200.00", pips: "20.0" },
      ifRulesFollowed: { r: "3.00", money: "300.00", pips: "30.0" },
      ruleBroken: 1,
      ruleBreaks: [{ kind: "unchecked_rule", trades: 1 }],
      worstDipR: "-1.00",
      streaks: { longestWin: 1, longestLoss: 1, current: { result: "loss", length: 1 } },
    });
    expect(res.body.equityCurve.map((p: any) => [p.tradeId, p.day, p.total.r, p.rulesFollowed.r])).toEqual([
      [ids.t1, "2026-12-01", "2.00", "2.00"],
      [ids.t2, "2026-12-02", "1.00", "2.00"],
      [ids.t3, "2026-12-03", "2.50", "3.50"],
      [ids.t4, "2026-12-04", "2.00", "3.00"],
    ]);
  });

  it("filters by trading day in the user's zone", async () => {
    const lagos = (await a.get("/analytics/summary?from=2026-12-02&to=2026-12-03")).body;
    expect(lagos).toMatchObject({ trades: 2, net: { r: "0.50" }, period: { from: "2026-12-02", to: "2026-12-03" } });
    // On a UTC clock the late trade belongs to the 1st.
    const utc = (await b.get("/analytics/summary?from=2026-12-01&to=2026-12-01")).body;
    expect(utc).toMatchObject({ trades: 2, net: { r: "1.00" } });
    expect((await b.get("/analytics/summary?from=2026-12-02&to=2026-12-02")).body.trades).toBe(0);
  });

  it("filters by session, instrument, setup and folder", async () => {
    expect((await a.get("/analytics/summary?session=london")).body).toMatchObject({ trades: 2, net: { r: "1.50" } });
    expect((await a.get("/analytics/summary?session=asia,overlap")).body).toMatchObject({ trades: 1, net: { r: "1.50" } });
    expect((await a.get(`/analytics/summary?instrumentId=${eurusd}&setupId=${setup.id}`)).body.trades).toBe(4);
    expect((await a.get(`/analytics/summary?accountId=${accountB}`)).body.trades).toBe(0);
    const folder = (await a.post("/folders", { name: "Overlap", filter: { sessions: ["overlap"] } })).body;
    expect(folder.id).toBeDefined();
    expect((await a.get(`/analytics/summary?folderId=${folder.id}`)).body).toMatchObject({ trades: 1, net: { r: "1.50" } });
    // Someone else's folder is not found.
    expect((await b.get(`/analytics/summary?folderId=${folder.id}`)).status).toBe(404);
  });

  it("keeps users apart and is empty with no trades", async () => {
    expect((await b.get("/analytics/summary")).body).toMatchObject({ trades: 2, net: { r: "1.00", money: "100.00" } });
    const c = client(h, await signUpAndSignIn(h, "empty@example.com"));
    expect((await c.get("/analytics/summary")).body).toMatchObject({
      trades: 0,
      winRate: null,
      avgR: null,
      profitFactor: null,
      net: { r: "0.00", money: "0.00", pips: "0.0" },
      worstDipR: "0.00",
      streaks: { longestWin: 0, longestLoss: 0, current: null },
      equityCurve: [],
    });
  });

  it("refuses a bad date", async () => {
    expect((await a.get("/analytics/summary?from=2026-13-01")).status).toBe(400);
  });
});

describe("GET /analytics/breakdown", () => {
  const groups = async (c: Client, by: string) => ((await c.get(`/analytics/breakdown?by=${by}`)).body.groups as any[]).map((g) => [g.key, g.trades, g.net.r]);
  const traded = async (c: Client, by: string) => (await groups(c, by)).filter((g) => g[1] !== 0);

  it("by session, in session order", async () => {
    // Every session is listed, empty ones too, then trades outside them.
    expect(await groups(a, "session")).toEqual([
      ["asia", 0, "0.00"],
      ["london", 2, "1.50"],
      ["overlap", 1, "1.50"],
      ["new_york", 0, "0.00"],
      ["none", 1, "-1.00"],
    ]);
    const london = (await a.get("/analytics/breakdown?by=session")).body.groups[1];
    expect(london).toMatchObject({ wins: 1, losses: 1, winRate: "50.0", avgR: "0.75", profitFactor: "4.00", net: { money: "150.00", pips: "15.0" } });
  });

  it("by weekday and hour in the user's zone", async () => {
    expect(await groups(a, "weekday")).toHaveLength(7);
    expect(await traded(a, "weekday")).toEqual([
      ["2", 1, "2.00"],
      ["3", 1, "-1.00"],
      ["4", 1, "1.50"],
      ["5", 1, "-0.50"],
    ]);
    expect(await traded(b, "weekday")).toEqual([["2", 2, "1.00"]]);
    expect(await groups(a, "hour")).toHaveLength(24);
    expect(await traded(a, "hour")).toEqual([
      ["0", 1, "-1.00"],
      ["9", 2, "1.50"],
      ["14", 1, "1.50"],
    ]);
  });

  it("by direction, setup and instrument", async () => {
    expect(await groups(a, "direction")).toEqual([
      ["long", 3, "0.50"],
      ["short", 1, "1.50"],
    ]);
    expect(await groups(a, "setup")).toEqual([[setup.id, 4, "2.00"]]);
    expect((await a.get("/analytics/breakdown?by=instrument")).body.groups[0]).toMatchObject({ key: eurusd, name: "EURUSD" });
    expect((await a.get("/analytics/breakdown?by=planet")).status).toBe(400);
  });
});

describe("GET /analytics/distribution", () => {
  it("bins R by the lower edge of equal-width bins, empty bins included", async () => {
    // [k, k + 1): 2 → 2, −1 → −1, 1.5 → 1, −0.5 → −1. Rounding to the nearest would put 1.5 in 2 and −0.5 in 0.
    const res = (await a.get("/analytics/distribution?width=1")).body;
    expect(res).toMatchObject({ width: "1", trades: 4, withoutR: 0 });
    expect(res.bins.map((x: any) => [x.r, x.trades])).toEqual([
      ["-1", 2],
      ["0", 0],
      ["1", 1],
      ["2", 1],
    ]);
    const half = (await a.get("/analytics/distribution?width=0.5")).body;
    expect(half.bins.map((x: any) => [x.r, x.trades]).filter((x: any) => x[1] > 0)).toEqual([
      ["-1", 1],
      ["-0.5", 1],
      ["1.5", 1],
      ["2", 1],
    ]);
    expect((await a.get("/analytics/distribution?width=3")).status).toBe(400);
  });
});

describe("GET /analytics/mistakes", () => {
  it("costs mistake tags, rule breaks and skipped rules in R, money and pips", async () => {
    const res = (await a.get("/analytics/mistakes")).body;
    expect(res.tags).toEqual([{ tagId: mistake, name: "Moved stop", trades: 1, net: { r: "-0.50", money: "-50.00", pips: "-5.0", unconvertedTrades: 0 } }]);
    expect(res.ruleBreaks).toEqual([{ kind: "unchecked_rule", trades: 1, net: { r: "-1.00", money: "-100.00", pips: "-10.0", unconvertedTrades: 0 } }]);
    expect(res.skippedRules).toEqual([
      { setupId: setup.id, setupName: "London breakout", kind: "entry", text: "Mark the Asia range", trades: 1, net: { r: "-1.00", money: "-100.00", pips: "-10.0", unconvertedTrades: 0 } },
    ]);
    expect((await b.get("/analytics/mistakes")).body).toMatchObject({ tags: [], ruleBreaks: [], skippedRules: [] });
  });
});

describe("GET /dashboard", () => {
  it("the week and the month to date", async () => {
    // Week of Mon 30 Nov – Sun 6 Dec (ISO week 49).
    const res = await a.get("/dashboard?period=week&date=2026-12-03");
    expect(res.status).toBe(200);
    expect(res.body.period).toEqual({ kind: "week", from: "2026-11-30", to: "2026-12-06", isoWeek: 49 });
    expect(res.body.summary).toMatchObject({ trades: 4, net: { r: "2.00" }, winRate: "50.0" });
    // The week starts in November, so the curve starts on 1 November.
    expect(res.body.equity).toMatchObject({ from: "2026-11-01", to: "2026-12-06", net: { r: "2.00" }, ifRulesFollowed: { r: "3.00" } });
    expect(res.body.recentTrades.map((t: any) => t.id)).toEqual([ids.t4, ids.t3, ids.t2, ids.t1]);
    expect(res.body.recentTrades[1]).toMatchObject({ result: "win", amounts: { r: "1.50" }, day: "2026-12-03", ruleBroken: false });
    // A trade needs both notes and a screenshot: none has a screenshot. No day has a review yet.
    expect(res.body.review).toEqual({ tradesNeedingNotes: 4, daysUnreviewed: 4, unreviewedDays: ["2026-12-01", "2026-12-02", "2026-12-03", "2026-12-04"] });
    expect(res.body.setups.map((s: any) => [s.key, s.trades])).toEqual([[setup.id, 4]]);
    expect(res.body.totalTrades).toBe(4);
    expect(res.body.lastSync).toBeNull();
  });

  it("an empty week", async () => {
    const res = (await a.get("/dashboard?period=week&date=2026-12-10")).body;
    expect(res.summary.trades).toBe(0);
    // The month's curve still has the month so far.
    expect(res.equity.points).toHaveLength(4);
    expect(res.review.daysUnreviewed).toBe(0);
  });
});

describe("GET /calendar", () => {
  it("days, weeks and month totals in the user's zone", async () => {
    await a.put("/reviews/2026-12-03", { wentWell: "Waited for the retest", reviewedAt: "2026-12-03T20:00:00.000Z", clientUpdatedAt: nextStamp() });
    const res = await a.get("/calendar?month=2026-12");
    expect(res.status).toBe(200);
    const day = (date: string) => res.body.days.find((d: any) => d.date === date);
    // Mon 30 Nov to Sun 3 Jan.
    expect(res.body.days).toHaveLength(35);
    expect(res.body.days[0]).toMatchObject({ date: "2026-11-30", inMonth: false, trades: 0, result: null });
    expect(day("2026-12-01")).toMatchObject({ trades: 1, wins: 1, net: { r: "2.00", money: "200.00" }, result: "win", ruleBroken: 0 });
    expect(day("2026-12-02")).toMatchObject({ trades: 1, losses: 1, net: { r: "-1.00" }, result: "loss", ruleBroken: 1 });
    expect(day("2026-12-03")).toMatchObject({ reviewWritten: true, reviewed: true, result: "win" });
    expect(res.body.weeks[0]).toMatchObject({ isoWeek: 49, from: "2026-11-30", to: "2026-12-06", trades: 4, net: { r: "2.00" } });
    expect(res.body.totals).toEqual({
      trades: 4,
      closed: 4,
      net: { r: "2.00", money: "200.00", pips: "20.0", unconvertedTrades: 0 },
      winRate: "50.0",
      tradingDays: 4,
      greenDays: 2,
      redDays: 2,
      reviewedDays: 1,
      ruleBroken: 1,
    });
    // The UTC user's two trades share the 1st.
    const utc = (await b.get("/calendar?month=2026-12")).body;
    expect(utc.days.find((d: any) => d.date === "2026-12-01")).toMatchObject({ trades: 2, net: { r: "1.00" } });
    expect(utc.totals).toMatchObject({ tradingDays: 1, reviewedDays: 0 });
  });

  it("an empty month and bad input", async () => {
    const res = (await a.get("/calendar?month=2027-02")).body;
    expect(res.days).toHaveLength(28);
    expect(res.totals).toMatchObject({ trades: 0, winRate: null, tradingDays: 0 });
    expect((await a.get("/calendar?month=2026-13")).status).toBe(400);
    expect((await a.get("/calendar?month=2026-12&from=2026-12-01")).status).toBe(400);
  });
});

describe("GET /search", () => {
  it("finds notes by word prefix, ranked, only the user's", async () => {
    const res = await a.get("/search?q=retes");
    expect(res.status).toBe(200);
    expect(res.body.trades.items.map((t: any) => t.id)).toEqual([ids.t1]);
    expect(res.body.trades.items[0].matched).toContain("notes");
    expect(res.body.trades.items[0].snippet).toContain("retest");
    expect(res.body.reviews.items.map((r: any) => r.date)).toEqual(["2026-12-03"]);
    expect((await b.get("/search?q=retest")).body).toMatchObject({ trades: { total: 0, items: [] }, reviews: { total: 0, items: [] } });
  });

  it("finds symbols, setups and tags", async () => {
    expect((await a.get("/search?q=eur")).body.trades.total).toBe(4);
    expect((await a.get("/search?q=london")).body.trades.total).toBe(4);
    expect((await a.get("/search?q=eur&limit=2")).body.trades).toMatchObject({ total: 4, items: [{}, {}] });
    const moved = (await a.get("/search?q=moved")).body;
    expect(moved.trades.items.map((t: any) => t.id)).toEqual([ids.t4]);
    expect(moved.tags).toMatchObject([{ id: mistake, name: "Moved stop", trades: 1, netR: "-0.50" }]);
    expect((await a.get("/search?q=%20%21")).status).toBe(400);
  });
});

/**
 * Review fixes 9–11, 14: a UTC user whose base is USD, with a CHF account no stored rate converts.
 *
 *   M1  Mon 30 Nov 10:00Z  EURUSD  +1.00R  +$100   (USD)
 *   M2  Tue  1 Dec 09:00Z  EURUSD  +1.00R  +$100   (USD)
 *   M3  Tue  1 Dec 11:00Z  EURUSD  no stop −$500   (USD, imported)
 *   M4  Wed  2 Dec 09:00Z  USDCHF  no stop −200 CHF (CHF, imported; no CHF→USD rate)
 */
describe("mixed results, unconverted money", () => {
  let m: Client;
  beforeAll(async () => {
    m = client(h, await signUpAndSignIn(h, "mixed@example.com"));
    const settings = (await m.get("/settings")).body;
    await m.put("/settings", { timezone: "UTC", displayUnit: settings.displayUnit, baseCurrency: "USD" });
    const usdAcc = (await m.post("/accounts", { name: "USD", accountCurrency: "USD", startingBalance: "10000" })).body.id;
    const chfAcc = (await m.post("/accounts", { name: "CHF", accountCurrency: "CHF", startingBalance: "10000" })).body.id;
    const usdchf = ((await m.get("/instruments")).body as any[]).find((i) => i.symbol === "USDCHF").id;
    const withR = (openedAt: string) =>
      m.put(`/trades/${uuidv7()}`, {
        accountId: usdAcc,
        instrumentId: eurusd,
        direction: "long",
        entryPrice: "1.10000",
        stopPrice: "1.09900",
        size: "1.00",
        riskMode: "amount",
        riskValue: "100",
        openedAt,
        exits: [{ id: uuidv7(), price: "1.10100", size: "1.00", at: new Date(Date.parse(openedAt) + 600_000).toISOString() }],
        clientUpdatedAt: nextStamp(),
      });
    expect((await withR("2026-11-30T10:00:00.000Z")).status).toBe(201);
    expect((await withR("2026-12-01T09:00:00.000Z")).status).toBe(201);
    const userId = (await m.get("/me")).body.id;
    const trades = h.app.get(TradesService);
    const noStop = (accountId: string, instrumentId: string, entry: string, exit: string, openedAt: string) =>
      trades.importTrade(
        userId,
        uuidv7(),
        {
          accountId,
          instrumentId,
          setupId: null,
          variantId: null,
          direction: "long",
          entryPrice: entry,
          stopPrice: null,
          targetPrice: null,
          size: "1.00",
          riskMode: null,
          riskValue: null,
          openedAt,
          exits: [{ id: uuidv7(), price: exit, size: "1.00", at: new Date(Date.parse(openedAt) + 600_000).toISOString() }],
          commission: "0",
          swapFunding: "0",
          leverage: null,
          notes: null,
          clientUpdatedAt: nextStamp(),
        },
        { source: "csv", externalId: uuidv7(), brokerPnl: null, importId: null },
      );
    await noStop(usdAcc, eurusd, "1.10000", "1.09500", "2026-12-01T11:00:00.000Z");
    await noStop(chfAcc, usdchf, "0.90000", "0.89800", "2026-12-02T09:00:00.000Z");
  });

  it("classifies every closed trade, and leaves only the unconverted one out of the money (10, 11)", async () => {
    const res = (await m.get("/analytics/summary?from=2026-11-30&to=2026-12-06")).body;
    expect(res).toMatchObject({ trades: 4, wins: 2, losses: 2, breakeven: 0 });
    expect(res.wins + res.losses + res.breakeven).toBe(res.trades);
    expect(res.net).toEqual({ r: "2.00", money: "-300.00", pips: "-50.0", unconvertedTrades: 1 });
    expect(res.expectancy.money).toBe("-100.00");
    const curve = res.equityCurve.map((p: any) => [p.total.money, p.total.unconvertedTrades]);
    expect(curve).toEqual([
      ["100.00", 0],
      ["200.00", 0],
      ["-300.00", 0],
      ["-300.00", 1],
    ]);
  });

  it("colours a day by R only when every trade has R, else by its money (9)", async () => {
    const res = (await m.get("/calendar?month=2026-12")).body;
    const day = (date: string) => res.days.find((d: any) => d.date === date);
    expect(day("2026-11-30")).toMatchObject({ net: { r: "1.00", money: "100.00" }, result: "win" });
    // +1R and a −$500 trade with no R: net R says win, the money shown says loss.
    expect(day("2026-12-01")).toMatchObject({ wins: 1, losses: 1, net: { r: "1.00", money: "-400.00" }, result: "loss" });
    // No R and no rate: the trade is a loss, the day has no colour rather than a wrong one.
    expect(day("2026-12-02")).toMatchObject({ losses: 1, net: { money: "0.00", unconvertedTrades: 1 }, result: null });
  });

  it("starts a two-month week's curve on the 1st of its first month (14)", async () => {
    const res = (await m.get("/dashboard?period=week&date=2026-12-02")).body;
    expect(res.equity.from).toBe("2026-11-01");
    expect(res.equity.points).toHaveLength(4);
    expect(res.equity.net).toEqual({ r: "2.00", money: "-300.00", pips: "-50.0", unconvertedTrades: 1 });
  });
});
