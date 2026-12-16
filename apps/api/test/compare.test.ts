import { v7 as uuidv7 } from "uuid";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { bestOf, type CompareItemDto } from "../src/compare/compare.controller.js";
import { type Client, client, signUpAndSignIn, startHarness, type Harness } from "./harness.js";

/**
 * GET /compare and saved comparisons, on a setup with its main variant and a testing variant that
 * replaces the second rule. EURUSD, 1 lot, 10-pip stop (1R = $100).
 *
 *   main          +2 (london), −1 (overlap), +1 (london)       3 trades, 2 wins, 66.7%, avg 0.67R,
 *                                                              net 2.00R, PF 3.00, dip −1.00, rules 100.0%
 *   Tight stop    +1 (london), −1 (london, a rule skipped)     2 trades, 1 win, 50.0%, avg 0.00R,
 *                                                              net 0.00R, PF 1.00, dip −1.00, rules 50.0%
 */
let h: Harness;
let a: Client;
let b: Client;
let setup: any;
let main: any;
let tight: any;
let otherVariant: string;

let stamp = 0;
const nextStamp = () => new Date(Date.UTC(2026, 11, 14) + ++stamp * 1000).toISOString();

async function put(c: Client, accountId: string, eurusd: string, s: any, variant: any, openedAt: string, exit: string, followed = true) {
  const res = await c.put(`/trades/${uuidv7()}`, {
    accountId,
    instrumentId: eurusd,
    setupId: s.id,
    variantId: variant.id,
    direction: "long",
    entryPrice: "1.10000",
    stopPrice: "1.09900",
    size: "1.00",
    openedAt,
    exits: [{ id: uuidv7(), price: exit, size: "1.00", at: new Date(Date.parse(openedAt) + 3600_000).toISOString() }],
    ruleChecks: variant.effectiveRules.map((r: any, i: number) => ({ setupRuleId: r.setupRuleId, variantRuleChangeId: r.variantRuleChangeId, followed: followed || i > 0 })),
    clientUpdatedAt: nextStamp(),
  });
  expect(res.status, JSON.stringify(res.body)).toBe(201);
}

beforeAll(async () => {
  h = await startHarness();
  a = client(h, await signUpAndSignIn(h, "comparer@example.com"));
  b = client(h, await signUpAndSignIn(h, "other-comparer@example.com"));
  const eurusd = ((await a.get("/instruments")).body as any[]).find((i) => i.symbol === "EURUSD").id;
  const settings = (await a.get("/settings")).body;
  await a.put("/settings", { timezone: "UTC", displayUnit: settings.displayUnit, baseCurrency: "USD" });
  const account = (await a.post("/accounts", { name: "Main", accountCurrency: "USD", startingBalance: "10000" })).body.id;
  setup = (
    await a.post("/setups", {
      name: "London breakout",
      riskMode: "amount",
      riskValue: "100",
      rules: [
        { kind: "entry", text: "Mark the Asia range" },
        { kind: "entry", text: "Enter on the retest" },
      ],
    })
  ).body;
  main = setup.variants[0];
  const created = await a.post(`/setups/${setup.id}/variants`, {
    name: "Tight stop",
    decideAfterTrades: 20,
    ruleChanges: [{ action: "replace", setupRuleId: main.effectiveRules[1].setupRuleId, text: "Enter on the break" }],
  });
  expect(created.status, JSON.stringify(created.body)).toBe(201);
  tight = created.body;

  await put(a, account, eurusd, setup, main, "2026-12-07T08:30:00.000Z", "1.10200");
  await put(a, account, eurusd, setup, main, "2026-12-08T13:30:00.000Z", "1.09900");
  await put(a, account, eurusd, setup, main, "2026-12-09T08:30:00.000Z", "1.10100");
  await put(a, account, eurusd, setup, tight, "2026-12-07T09:00:00.000Z", "1.10100");
  await put(a, account, eurusd, setup, tight, "2026-12-08T09:00:00.000Z", "1.09900", false);

  otherVariant = (await b.post("/setups", { name: "Mine", riskMode: "amount", riskValue: "100", rules: [] })).body.variants[0].id;
});
afterAll(async () => {
  await h?.close();
});

describe("GET /compare", () => {
  it("measures each variant and finds what differs", async () => {
    const A = `variant:${main.id}`;
    const B = `variant:${tight.id}`;
    const res = await a.get(`/compare?items=${A},${B}`);
    expect(res.status, JSON.stringify(res.body)).toBe(200);
    const [x, y] = res.body.items;
    expect(x).toMatchObject({
      ref: A,
      setupName: "London breakout",
      variantKey: main.key,
      variantStatus: "main",
      trades: 3,
      wins: 2,
      winRate: "66.7",
      avgR: "0.67",
      netR: "2.00",
      net: { money: "200.00", pips: "20.0" },
      profitFactor: "3.00",
      worstDipR: "-1.00",
      rulesFollowedPct: "100.0",
      bestSession: "london",
      series: ["2.00", "1.00", "2.00"],
    });
    expect(y).toMatchObject({
      ref: B,
      name: "Tight stop",
      variantStatus: "testing",
      decideAfterTrades: 20,
      trades: 2,
      wins: 1,
      winRate: "50.0",
      avgR: "0.00",
      netR: "0.00",
      profitFactor: "1.00",
      worstDipR: "-1.00",
      rulesFollowedPct: "50.0",
      bestSession: "london",
      series: ["1.00", "0.00"],
    });
    expect(res.body.best).toEqual({ winRate: [A], avgR: [A], netR: [A], profitFactor: [A], worstDipR: [A, B], rulesFollowedPct: [A] });
    expect(res.body.ruleDifferences).toEqual([
      {
        a: A,
        b: B,
        setupId: setup.id,
        rulesA: 2,
        rulesB: 2,
        same: [1],
        differences: [{ numberA: 2, numberB: 2, kind: "entry", textA: "Enter on the retest", textB: "Enter on the break" }],
      },
    ]);
    // Equal dips: no "smaller dip" finding.
    expect(res.body.findings.map((f: any) => f.text)).toEqual([
      `Higher average R: ${x.name}, +0.7R vs 0.0R`,
      `Higher win rate: ${x.name}, 67% vs 50%`,
      `More rules followed: ${x.name}, 100% vs 50%`,
      "Tight stop: 2 of 20 trades so far",
    ]);
  });

  it("a whole setup, a period, and an item with no trades", async () => {
    const res = (await a.get(`/compare?items=setup:${setup.id},variant:${tight.id}&from=2026-12-08&to=2026-12-31`)).body;
    expect(res.items.map((i: any) => [i.name, i.trades, i.netR])).toEqual([
      ["London breakout", 3, "-1.00"],
      ["Tight stop", 1, "-1.00"],
    ]);
    const empty = (await a.get(`/compare?items=variant:${main.id},variant:${tight.id}&from=2027-01-01`)).body;
    expect(empty.items.map((i: any) => [i.trades, i.winRate, i.avgR, i.series])).toEqual([
      [0, null, null, []],
      [0, null, null, []],
    ]);
    expect(empty.findings.map((f: any) => f.kind)).toEqual(["no_trades", "no_trades"]);
  });

  it("refuses too few, too many, repeated, malformed and other users' items", async () => {
    expect((await a.get(`/compare?items=variant:${main.id}`)).status).toBe(400);
    expect((await a.get(`/compare?items=variant:${main.id},variant:${main.id}`)).status).toBe(400);
    expect((await a.get(`/compare?items=${Array(5).fill(0).map(() => `variant:${uuidv7()}`).join(",")}`)).status).toBe(400);
    expect((await a.get(`/compare?items=variant:${main.id},trade:${uuidv7()}`)).status).toBe(400);
    const other = await a.get(`/compare?items=variant:${main.id},variant:${otherVariant}`);
    expect(other.status).toBe(404);
    expect(other.body.code).toBe("variant_not_found");
  });
});

describe("/comparisons", () => {
  it("saves, lists and deletes, only the user's", async () => {
    const created = await a.post("/comparisons", {
      name: "Stops",
      items: [
        { setupId: setup.id, variantId: main.id },
        { setupId: setup.id, variantId: tight.id },
      ],
      from: "2026-12-01",
    });
    expect(created.status, JSON.stringify(created.body)).toBe(201);
    expect(created.body).toMatchObject({ name: "Stops", from: "2026-12-01", to: null, items: [{ ref: `variant:${main.id}` }, { ref: `variant:${tight.id}` }] });
    expect((await a.get("/comparisons")).body.items.map((c: any) => c.id)).toEqual([created.body.id]);
    expect((await b.get("/comparisons")).body.items).toEqual([]);
    expect((await b.del(`/comparisons/${created.body.id}`)).status).toBe(404);
    expect((await a.post("/comparisons", { name: "Bad", items: [{ setupId: setup.id, variantId: otherVariant }, { setupId: setup.id }] })).status).toBe(400);
    expect((await a.post("/comparisons", { name: "Bad", items: [{ setupId: setup.id }, { setupId: setup.id, variantId: main.id }], from: "2026-12-09", to: "2026-12-01" })).status).toBe(400);
    expect((await a.del(`/comparisons/${created.body.id}`)).status).toBe(204);
    expect((await a.get("/comparisons")).body.items).toEqual([]);
  });
});

describe("best of (8)", () => {
  const item = (ref: string, over: Partial<CompareItemDto>) =>
    ({ ref, trades: 3, winRate: "50.0", avgR: "0.50", netR: "1.00", profitFactor: "2.00", worstDipR: "-1.00", rulesFollowedPct: "100.0", ...over }) as CompareItemDto;

  it("a profit factor with wins and no losses is infinite, so it is the best", () => {
    const best = bestOf([item("a", { profitFactor: "3.00" }), item("b", { profitFactor: null, netR: "2.00" }), item("c", { profitFactor: "1.00" })]);
    expect(best.profitFactor).toEqual(["b"]);
  });

  it("no R won or lost is no profit factor at all", () => {
    expect(bestOf([item("a", { profitFactor: "3.00" }), item("b", { profitFactor: null, netR: "0.00" })]).profitFactor).toEqual([]);
    expect(bestOf([item("a", { profitFactor: null, netR: "1.00" }), item("b", { profitFactor: null, netR: "2.00" })]).profitFactor).toEqual(["a", "b"]);
  });
});
