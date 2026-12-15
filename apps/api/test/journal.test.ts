import { v7 as uuidv7 } from "uuid";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { DATABASE, type Database } from "../src/db/client.js";
import { fxRates } from "../src/db/schema/index.js";
import { type Client, client, signUpAndSignIn, startHarness, type Harness } from "./harness.js";

/** Settings, accounts, instruments, the playbook, tags, folders and reviews, end to end. */
let h: Harness;
let a: Client;
let b: Client;
let eurusd: string;

beforeAll(async () => {
  h = await startHarness();
  const db = h.app.get<Database>(DATABASE);
  const rows = [];
  for (let d = 1; d <= 14; d++) rows.push({ date: `2026-12-${String(d).padStart(2, "0")}`, base: "EUR", quote: "USD", rate: "1.1" });
  await db.insert(fxRates).values(rows).onConflictDoNothing();
  a = client(h, await signUpAndSignIn(h, "owner@example.com"));
  b = client(h, await signUpAndSignIn(h, "someone@example.com"));
  eurusd = ((await a.get("/instruments")).body as any[]).find((i) => i.symbol === "EURUSD").id;
});
afterAll(async () => {
  await h?.close();
});

/** A closed EURUSD long: entry 1.0845, stop 1.0829 (16 pips), 1 lot, so 1R = $160 in a USD account. */
function trade(accountId: string, setupId: string | null, over: Record<string, unknown> = {}) {
  return {
    accountId,
    instrumentId: eurusd,
    setupId,
    direction: "long",
    entryPrice: "1.0845",
    stopPrice: "1.0829",
    targetPrice: "1.0877",
    size: "1",
    openedAt: "2026-12-10T09:00:00.000Z",
    exits: [],
    clientUpdatedAt: new Date().toISOString(),
    ...(setupId ? {} : { riskMode: "pct", riskValue: "1" }),
    ...over,
  };
}
const exitAt = (price: string, at = "2026-12-10T10:00:00.000Z", size = "1") => [{ id: uuidv7(), price, size, at }];

describe("settings", () => {
  it("starts with the defaults and today's session hours in the user's zone", async () => {
    const res = await a.get("/settings");
    expect(res.status).toBe(200);
    expect(res.body).toMatchObject({ timezone: "Africa/Lagos", displayUnit: "r", baseCurrency: "USD", version: 1 });
    expect(res.body.sessionTimes.map((s: any) => s.session)).toEqual(["asia", "london", "overlap", "new_york"]);
    expect(res.body.sessionTimes[0]).toEqual({ session: "asia", start: "01:00", end: "10:00" });
  });

  it("validates the zone, replaces the settings and refuses an old version", async () => {
    expect((await a.put("/settings", { timezone: "Mars/Olympus", displayUnit: "r", baseCurrency: "USD" })).status).toBe(400);
    const ok = await a.put("/settings", { timezone: "Europe/London", displayUnit: "money", baseCurrency: "GBP" }, { "if-match": "1" });
    expect(ok.body).toMatchObject({ timezone: "Europe/London", displayUnit: "money", baseCurrency: "GBP", version: 2 });
    const stale = await a.put("/settings", { timezone: "Africa/Lagos", displayUnit: "r", baseCurrency: "USD" }, { "if-match": "1" });
    expect(stale.status).toBe(409);
    expect(stale.body.current.timezone).toBe("Europe/London");
    await a.put("/settings", { timezone: "Africa/Lagos", displayUnit: "r", baseCurrency: "USD" });
    expect((await b.get("/settings")).body.timezone).toBe("Africa/Lagos");
  });
});

describe("accounts and deposits/withdrawals", () => {
  let account: any;

  it("creates an account and computes equity from balance, closed trades and transactions", async () => {
    account = (await a.post("/accounts", { name: "IC Markets · Raw", broker: "IC Markets", platform: "MT5", accountCurrency: "USD", startingBalance: "35000" })).body;
    expect(account).toMatchObject({ equity: "35000.00", startingBalance: "35000.00", deposits: "0.00", version: 1 });
    await a.put(`/trades/${uuidv7()}`, trade(account.id, null, { exits: exitAt("1.0877") }));
    const dep = await a.post(`/accounts/${account.id}/transactions`, { kind: "deposit", amount: "1000", at: "2026-11-14T10:00:00.000Z", note: "Top-up" });
    expect(dep.status).toBe(201);
    const wd = await a.post(`/accounts/${account.id}/transactions`, { kind: "withdrawal", amount: "1500", at: "2026-12-02T10:00:00.000Z" });
    const got = (await a.get(`/accounts/${account.id}`)).body;
    // 35000 + 320 (2R of $160) + 1000 − 1500
    expect(got).toMatchObject({ equity: "34820.00", closedNet: "320.00", deposits: "1000.00", withdrawals: "1500.00", closedTrades: 1, openTrades: 0 });

    const list = (await a.get(`/accounts/${account.id}/transactions?limit=1`)).body;
    expect(list.items.map((t: any) => t.kind)).toEqual(["withdrawal"]);
    expect((await a.get(`/accounts/${account.id}/transactions?cursor=${list.nextCursor}`)).body.items.map((t: any) => t.kind)).toEqual(["deposit"]);

    expect((await a.del(`/accounts/${account.id}/transactions/${wd.body.id}`)).status).toBe(204);
    expect((await a.get("/accounts")).body.items[0].equity).toBe("36320.00");
    expect((await a.post(`/accounts/${account.id}/transactions`, { kind: "deposit", amount: "0", at: "2026-12-02T10:00:00.000Z" })).status).toBe(400);
  });

  it("edits the starting balance with If-Match and locks the currency once trades exist", async () => {
    const stale = await a.patch(`/accounts/${account.id}`, { startingBalance: "30000" }, { "if-match": "9" });
    expect(stale.status).toBe(409);
    expect(stale.body.current.equity).toBe("36320.00");
    const ok = await a.patch(`/accounts/${account.id}`, { startingBalance: "30000" }, { "if-match": "1" });
    expect(ok.body).toMatchObject({ startingBalance: "30000.00", equity: "31320.00", version: 2 });
    expect((await a.patch(`/accounts/${account.id}`, { accountCurrency: "EUR" })).body.code).toBe("currency_locked");
  });

  it("keeps accounts private", async () => {
    expect((await b.get(`/accounts/${account.id}`)).status).toBe(404);
    expect((await b.patch(`/accounts/${account.id}`, { name: "Mine" })).status).toBe(404);
    expect((await b.get(`/accounts/${account.id}/transactions`)).status).toBe(404);
    expect((await b.post(`/accounts/${account.id}/transactions`, { kind: "deposit", amount: "5", at: "2026-12-02T10:00:00.000Z" })).status).toBe(404);
    expect((await b.get("/accounts")).body.items).toEqual([]);
  });
});

describe("instrument overrides", () => {
  it("adds and edits the user's own instruments, shadowing global rows for that user only", async () => {
    const edited = await a.patch(`/instruments/${eurusd}`, { contractSize: "10000" });
    expect(edited.status).toBe(200);
    expect(edited.body).toMatchObject({ symbol: "EURUSD", contractSize: "10000", scope: "user", needsBrokerCheck: false });
    expect(edited.body.id).not.toBe(eurusd);
    const mine = ((await a.get("/instruments")).body as any[]).find((i) => i.symbol === "EURUSD");
    expect(mine).toMatchObject({ id: edited.body.id, scope: "user" });
    expect(((await b.get("/instruments")).body as any[]).find((i) => i.symbol === "EURUSD").scope).toBe("global");

    const again = await a.patch(`/instruments/${edited.body.id}`, { pipSize: "0.0001", sizeStep: "0.1" }, { "if-match": "1" });
    expect(again.body).toMatchObject({ sizeStep: "0.1", version: 2 });
    const created = await a.post("/instruments", { symbol: "UK100", assetClass: "index", baseCcy: null, quoteCcy: "GBP", pipSize: "1", contractSize: "1", sizeStep: "0.1", pricePrecision: 1 });
    expect(created.status).toBe(201);
    expect((await a.post("/instruments", { symbol: "UK100", assetClass: "index", quoteCcy: "GBP", pipSize: "1", contractSize: "1", sizeStep: "0.1", pricePrecision: 1 })).status).toBe(409);
    expect((await b.patch(`/instruments/${created.body.id}`, { pipSize: "2" })).status).toBe(404);
    expect((await a.post("/instruments", { symbol: "BAD", assetClass: "fx", quoteCcy: "USD", pipSize: "0", contractSize: "1", sizeStep: "1", pricePrecision: 1 })).status).toBe(400);
  });
});

describe("playbook: setups, rules, variants", () => {
  let setup: any;
  let account: string;
  let rule: Record<string, string>;
  let b2: any;

  it("creates a setup with its Base rules and an A · Base main variant", async () => {
    account = (await a.post("/accounts", { name: "Playbook", accountCurrency: "USD", startingBalance: "100000" })).body.id;
    const res = await a.post("/setups", {
      name: "London breakout",
      sessions: ["london"],
      instrumentIds: [eurusd],
      riskMode: "pct",
      riskValue: "0.5",
      dailyLossStopR: "2",
      maxTradesPerDay: 2,
      cooloffMinutes: 30,
      rules: [
        { kind: "entry", text: "Mark the range" },
        { kind: "entry", text: "Wait for a close outside" },
        { kind: "skip", text: "Red-folder news" },
      ],
    });
    expect(res.status).toBe(201);
    setup = res.body;
    rule = Object.fromEntries(setup.rules.map((r: any) => [r.text, r.id]));
    expect(setup.variants).toHaveLength(1);
    expect(setup.variants[0]).toMatchObject({ key: "A", name: "Base", status: "main", decideAfterTrades: 20 });
    expect(setup.variants[0].effectiveRules.map((r: any) => r.text)).toEqual(["Mark the range", "Wait for a close outside", "Red-folder news"]);
    expect(setup.limits).toEqual({ riskMode: "pct", riskValue: "0.5", dailyLossStopR: "2", maxTradesPerDay: 2, cooloffMinutes: 30 });
  });

  it("creates a variant from the main one with replaced, added and removed rules and its own risk", async () => {
    const res = await a.post(`/setups/${setup.id}/variants`, {
      name: "Tight stop",
      riskMode: "amount",
      riskValue: "150",
      ruleChanges: [
        { action: "replace", setupRuleId: rule["Wait for a close outside"], text: "Wait for a 5m close outside" },
        { action: "remove", setupRuleId: rule["Red-folder news"] },
        { action: "add", kind: "entry", text: "Stop inside the range", position: 1 },
      ],
    });
    expect(res.status).toBe(201);
    b2 = res.body;
    expect(b2).toMatchObject({ key: "B", status: "testing", parentVariantId: setup.variants[0].id });
    expect(b2.limits).toMatchObject({ riskMode: "amount", riskValue: "150", maxTradesPerDay: 2 });
    expect(b2.effectiveRules.map((r: any) => r.text)).toEqual(["Mark the range", "Stop inside the range", "Wait for a 5m close outside"]);
    expect(b2.effectiveRules[2].variantRuleChangeId).toBeTruthy();

    const c = (await a.post(`/setups/${setup.id}/variants`, { name: "Copy of B", parentVariantId: b2.id })).body;
    expect(c.key).toBe("C");
    expect(c.effectiveRules.map((r: any) => r.text)).toEqual(b2.effectiveRules.map((r: any) => r.text));
    expect(c.limits.riskValue).toBe("150");
    expect((await a.del(`/variants/${c.id}`)).body).toEqual({ outcome: "deleted" });
  });

  it("snapshots a trade's checklist and keeps it when the variant's rules change later", async () => {
    const id = uuidv7();
    const checks = b2.effectiveRules.map((r: any) => ({ setupRuleId: r.setupRuleId, variantRuleChangeId: r.variantRuleChangeId, followed: true }));
    const logged = await a.put(`/trades/${id}`, trade(account, setup.id, { variantId: b2.id, ruleChecks: checks, size: "0.9", exits: exitAt("1.0861", undefined, "0.9") }));
    expect(logged.status).toBe(201);
    expect(logged.body.ruleChecks.map((c: any) => c.text)).toEqual(["Mark the range", "Stop inside the range", "Wait for a 5m close outside"]);
    expect(logged.body.ruleBreaks).toEqual([]);

    const keep = b2.ruleChanges.filter((c: any) => c.action !== "add").map((c: any) => ({ id: c.id, action: c.action, setupRuleId: c.setupRuleId, text: c.text }));
    const edited = await a.patch(`/variants/${b2.id}`, { ruleChanges: [...keep, { action: "add", kind: "skip", text: "Friday afternoon", position: 9 }] }, { "if-match": String(b2.version) });
    expect(edited.status).toBe(200);
    expect(edited.body.effectiveRules.map((r: any) => r.text)).toEqual(["Mark the range", "Wait for a 5m close outside", "Friday afternoon"]);
    // The dropped "add" was checked by a trade, so it is archived, not deleted; the trade keeps it.
    const after = (await a.get(`/trades/${id}`)).body;
    expect(after.ruleChecks.map((c: any) => c.text)).toEqual(["Mark the range", "Stop inside the range", "Wait for a 5m close outside"]);
    expect(after.ruleBreaks).toEqual([]);
    b2 = edited.body;
  });

  it("shows per-variant results and testing progress", async () => {
    await a.put(`/trades/${uuidv7()}`, trade(account, setup.id, { variantId: b2.id, size: "0.9", openedAt: "2026-12-11T09:00:00.000Z", exits: exitAt("1.0829", "2026-12-11T10:00:00.000Z", "0.9") }));
    const s = (await a.get(`/setups/${setup.id}`)).body;
    const variantB = s.variants.find((v: any) => v.key === "B");
    // One win at +1R (checked), one loss at −1R with no checks (an unchecked rule).
    expect(variantB.stats).toEqual({ trades: 2, openTrades: 0, wins: 1, losses: 1, breakeven: 0, winRate: "50.0", avgR: "0.00", netR: "0.00", rulesFollowedPct: "50.0" });
    expect(variantB.decideAfterTrades).toBe(20);
    expect(s.stats.trades).toBe(2);
    expect(s.variants.find((v: any) => v.key === "A").stats.trades).toBe(0);
  });

  it("promotes a variant: the old main becomes testing, exactly one main", async () => {
    const res = await a.post(`/variants/${b2.id}/promote`);
    expect(res.body.status).toBe("main");
    const variants = (await a.get(`/setups/${setup.id}/variants`)).body;
    expect(variants.filter((v: any) => v.status === "main").map((v: any) => v.key)).toEqual(["B"]);
    expect(variants.find((v: any) => v.key === "A").status).toBe("testing");
    expect((await a.del(`/variants/${b2.id}`)).status).toBe(409);
    expect((await a.patch(`/variants/${b2.id}`, { status: "retired" })).body.code).toBe("main_variant");
    // A trade with no variant goes to the main one.
    const t = await a.put(`/trades/${uuidv7()}`, trade(account, setup.id, { size: "0.9", openedAt: "2026-12-12T09:00:00.000Z" }));
    expect(t.body.variantKey).toBe("B");
    // A variant with trades is retired, not deleted.
    expect((await a.post(`/variants/${variants.find((v: any) => v.key === "A").id}/promote`)).body.status).toBe("main");
    expect((await a.del(`/variants/${b2.id}`)).body).toEqual({ outcome: "archived" });
    expect((await a.get(`/setups/${setup.id}/variants`)).body.find((v: any) => v.key === "B").status).toBe("retired");
  });

  it("adds, rewords, reorders and deletes Base rules; a checked rule is archived", async () => {
    const added = await a.post(`/setups/${setup.id}/rules`, { kind: "entry", text: "Trend on H4", position: 1 });
    expect(added.body.position).toBe(1);
    let rules = (await a.get(`/setups/${setup.id}/rules`)).body;
    expect(rules.map((r: any) => [r.position, r.text])).toEqual([
      [1, "Trend on H4"],
      [2, "Mark the range"],
      [3, "Wait for a close outside"],
      [4, "Red-folder news"],
    ]);
    const ids = rules.map((r: any) => r.id).reverse();
    rules = (await a.post(`/setups/${setup.id}/rules/reorder`, { ruleIds: ids })).body;
    expect(rules.map((r: any) => r.text)).toEqual(["Red-folder news", "Wait for a close outside", "Mark the range", "Trend on H4"]);
    expect((await a.post(`/setups/${setup.id}/rules/reorder`, { ruleIds: ids.slice(1) })).body.code).toBe("rule_ids_mismatch");
    expect((await a.patch(`/setups/${setup.id}/rules/${added.body.id}`, { text: "Trend on D1" }, { "if-match": "9" })).status).toBe(409);
    expect((await a.del(`/setups/${setup.id}/rules/${added.body.id}`)).body).toEqual({ outcome: "deleted" });
    expect((await a.del(`/setups/${setup.id}/rules/${rule["Mark the range"]}`)).body).toEqual({ outcome: "archived" });
    expect((await a.get(`/setups/${setup.id}/rules`)).body.map((r: any) => [r.position, r.text])).toEqual([
      [1, "Red-folder news"],
      [2, "Wait for a close outside"],
    ]);
  });

  it("deletes a setup without trades and archives one with them", async () => {
    const empty = (await a.post("/setups", { name: "Empty", riskMode: "amount", riskValue: "100" })).body;
    expect((await a.del(`/setups/${empty.id}`)).body).toEqual({ outcome: "deleted" });
    expect((await a.del(`/setups/${setup.id}`)).body).toEqual({ outcome: "archived" });
    expect((await a.get("/setups")).body.items.map((s: any) => s.id)).not.toContain(setup.id);
    expect((await a.get("/setups?includeArchived=true")).body.items.map((s: any) => s.id)).toContain(setup.id);
  });

  it("keeps setups and variants private", async () => {
    expect((await b.get(`/setups/${setup.id}`)).status).toBe(404);
    expect((await b.patch(`/setups/${setup.id}`, { name: "x" })).status).toBe(404);
    expect((await b.post(`/setups/${setup.id}/rules`, { kind: "entry", text: "x" })).status).toBe(404);
    expect((await b.post(`/setups/${setup.id}/variants`, { name: "x" })).status).toBe(404);
    expect((await b.patch(`/variants/${b2.id}`, { name: "x" })).status).toBe(404);
    expect((await b.post(`/variants/${b2.id}/promote`)).status).toBe(404);
    expect((await b.get("/setups?includeArchived=true")).body.items).toEqual([]);
  });
});

describe("tags and folders", () => {
  it("creates, renames, reorders and deletes tags by kind", async () => {
    const fomo = (await a.post("/tags", { kind: "mood", name: "FOMO" })).body;
    const calm = (await a.post("/tags", { kind: "mood", name: "Calm" })).body;
    expect([fomo.position, calm.position]).toEqual([0, 1]);
    expect((await a.post("/tags", { kind: "mood", name: "Calm" })).status).toBe(409);
    expect((await a.patch(`/tags/${calm.id}`, { name: "Steady" }, { "if-match": "1" })).body).toMatchObject({ name: "Steady", version: 2 });
    const order = (await a.post("/tags/reorder", { kind: "mood", tagIds: [calm.id, fomo.id] })).body;
    expect(order.map((t: any) => t.name)).toEqual(["Steady", "FOMO"]);
    expect((await a.get("/tags?kind=mood&limit=1")).body.nextCursor).toBeTruthy();
    expect((await b.patch(`/tags/${calm.id}`, { name: "x" })).status).toBe(404);
    expect((await b.del(`/tags/${calm.id}`)).status).toBe(404);
    expect((await a.del(`/tags/${calm.id}`)).status).toBe(204);
    expect((await a.get("/tags?kind=mood")).body.items.map((t: any) => [t.name, t.position])).toEqual([["FOMO", 0]]);
  });

  it("saves folders with a filter and counts their trades", async () => {
    const f = (await a.post("/folders", { name: "London session", filter: { sessions: ["london"], lastDays: 3650 } })).body;
    expect(f.filter).toEqual({ sessions: ["london"], lastDays: 3650 });
    expect(f.trades).toBeGreaterThan(0);
    expect((await a.post("/folders", { name: "Bad", filter: { result: "huge" } })).status).toBe(400);
    const g = (await a.post("/folders", { name: "Wins", filter: { result: "win" } })).body;
    expect((await a.post("/folders/reorder", { folderIds: [g.id, f.id] })).body.map((x: any) => x.name)).toEqual(["Wins", "London session"]);
    expect((await a.patch(`/folders/${g.id}`, { name: "Winners" }, { "if-match": "1" })).status).toBe(409);
    expect((await b.get(`/folders/${f.id}`)).status).toBe(404);
    expect((await a.del(`/folders/${g.id}`)).status).toBe(204);
    expect((await a.get("/folders")).body.items.map((x: any) => x.name)).toEqual(["London session"]);
  });
});

describe("daily reviews", () => {
  it("reads an empty day, creates once, and needs the version to change it", async () => {
    const empty = (await a.get("/reviews/2026-12-10")).body;
    expect(empty).toMatchObject({ date: "2026-12-10", exists: false, version: 0, wentWell: null });
    expect(empty.day.trades).toBeGreaterThan(0);
    const created = await a.put("/reviews/2026-12-10", { wentWell: "Waited for the retest", focus: 4, reviewedAt: "2026-12-10T20:00:00.000Z", clientUpdatedAt: "2026-12-10T20:00:00.000Z" });
    expect(created.status).toBe(201);
    expect(created.body).toMatchObject({ exists: true, version: 1, wentWell: "Waited for the retest", focus: 4 });
    // An offline write for a day that already has one: the server's copy wins.
    const offline = await a.put("/reviews/2026-12-10", { wentWell: "From the phone", clientUpdatedAt: "2026-12-10T20:05:00.000Z" });
    expect(offline.status).toBe(409);
    expect(offline.body.current.wentWell).toBe("Waited for the retest");
    const updated = await a.put("/reviews/2026-12-10", { wentWell: "Edited", focus: 5, clientUpdatedAt: "2026-12-10T20:10:00.000Z" }, { "if-match": "1" });
    expect(updated.body).toMatchObject({ version: 2, wentWell: "Edited", focus: 5, reviewedAt: null });
    expect((await a.put("/reviews/2026-12-11", { focus: 9, clientUpdatedAt: "2026-12-11T20:00:00.000Z" })).status).toBe(400);
    expect((await a.put("/reviews/2026-12-12", { focus: 3 })).status).toBe(400);
    expect((await a.get("/reviews/2026-02-30")).status).toBe(400);
    expect((await b.get("/reviews/2026-12-10")).body.exists).toBe(false);
  });
});
