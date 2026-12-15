import { eq } from "drizzle-orm";
import { v7 as uuidv7 } from "uuid";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { DATABASE, type Database } from "../src/db/client.js";
import { fxRates, trades } from "../src/db/schema/index.js";
import { RuleBreaksService } from "../src/trades/rule-breaks.service.js";
import { type Client, client, FrankfurterStub, signUpAndSignIn, startHarness, type Harness } from "./harness.js";

/**
 * Writes under concurrency, replays, validation of every update body, cursors, trade snapshots,
 * partial exits, exchange rates and the re-judging of rule breaks.
 */
let h: Harness;
let db: Database;
let a: Client;
let b: Client;
let instruments: Record<string, string>;
const stub = new FrankfurterStub();

const at = (day: string, time: string) => `${day}T${time}:00.000Z`;
let stamp = 0;
const nextStamp = () => new Date(Date.UTC(2026, 11, 14) + ++stamp * 1000).toISOString();

async function newAccount(c: Client, startingBalance = "10000", accountCurrency = "USD"): Promise<string> {
  const res = await c.post("/accounts", { name: `Account ${uuidv7().slice(-6)}`, accountCurrency, startingBalance });
  expect(res.status).toBe(201);
  return res.body.id;
}

async function newSetup(c: Client, over: Record<string, unknown> = {}) {
  const res = await c.post("/setups", { name: `Setup ${uuidv7().slice(-6)}`, riskMode: "amount", riskValue: "1000", rules: [{ kind: "entry", text: "With the trend" }], ...over });
  expect(res.status).toBe(201);
  return res.body;
}

/** An open EURUSD long, 16 pips of stop; with `size` 1 that is $160 of risk in a USD account. */
function tradeBody(accountId: string, over: Record<string, unknown> = {}) {
  return {
    accountId,
    instrumentId: instruments.EURUSD,
    direction: "long",
    entryPrice: "1.0845",
    stopPrice: "1.0829",
    size: "1",
    openedAt: at("2026-12-10", "09:00"),
    exits: [],
    riskMode: "pct",
    riskValue: "1",
    clientUpdatedAt: nextStamp(),
    ...over,
  };
}
const withSetup = (setup: any) => ({ setupId: setup.id, riskMode: undefined, riskValue: undefined });

/** PUT an existing trade again with its current version. */
async function edit(c: Client, id: string, over: Record<string, unknown>) {
  const current = (await c.get(`/trades/${id}`)).body;
  return c.put(
    `/trades/${id}`,
    {
      accountId: current.accountId,
      instrumentId: current.instrumentId,
      setupId: current.setupId,
      direction: current.direction,
      entryPrice: current.entryPrice,
      stopPrice: current.stopPrice,
      targetPrice: current.targetPrice,
      size: current.size,
      openedAt: current.openedAt,
      exits: current.exits,
      commission: current.commission,
      swapFunding: current.swapFunding,
      notes: current.notes,
      ...(current.setupId ? {} : { riskMode: current.riskMode, riskValue: current.riskValue }),
      clientUpdatedAt: nextStamp(),
      ...over,
    },
    { "if-match": String(current.version) },
  );
}

beforeAll(async () => {
  h = await startHarness({ frankfurter: stub });
  db = h.app.get<Database>(DATABASE);
  const rows = [];
  for (let d = 1; d <= 14; d++) rows.push({ date: `2026-12-${String(d).padStart(2, "0")}`, base: "EUR", quote: "USD", rate: "1.1" });
  await db.insert(fxRates).values(rows).onConflictDoNothing();
  a = client(h, await signUpAndSignIn(h, "writer@example.com"));
  b = client(h, await signUpAndSignIn(h, "bystander@example.com"));
  instruments = Object.fromEntries(((await a.get("/instruments")).body as any[]).map((i) => [i.symbol, i.id]));
});
afterAll(async () => {
  await h?.close();
});

describe("concurrent writes", () => {
  it("judges trades written at the same moment exactly as if they had come one by one", async () => {
    const account = await newAccount(a);
    const setup = await newSetup(a, { maxTradesPerDay: 1 });
    const times = ["09:00", "10:00", "11:00", "12:00", "13:00"];
    const together = times.map(() => uuidv7());
    const apart = times.map(() => uuidv7());
    const results = await Promise.all(together.map((id, i) => a.put(`/trades/${id}`, tradeBody(account, { ...withSetup(setup), openedAt: at("2026-12-08", times[i]!) }))));
    expect(results.map((r) => r.status)).toEqual(times.map(() => 201));
    for (const [i, id] of apart.entries()) await a.put(`/trades/${id}`, tradeBody(account, { ...withSetup(setup), openedAt: at("2026-12-09", times[i]!) }));

    const breaks = async (ids: string[]) => Promise.all(ids.map(async (id) => (await a.get(`/trades/${id}`)).body.ruleBreaks));
    const sequential = await breaks(apart);
    expect(sequential).toEqual([["unchecked_rule"], ...times.slice(1).map(() => ["unchecked_rule", "over_max_trades_per_day"])]);
    expect(await breaks(together)).toEqual(sequential);
  });

  it("answers the same new trade sent three times at once with one 201 and two replays", async () => {
    const account = await newAccount(a);
    const id = uuidv7();
    const sent = tradeBody(account);
    const results = await Promise.all([a.put(`/trades/${id}`, sent), a.put(`/trades/${id}`, sent), a.put(`/trades/${id}`, sent)]);
    expect(results.map((r) => r.status).sort()).toEqual([200, 200, 201]);
    expect(results.every((r) => r.body.id === id && r.body.version === 1)).toBe(true);
  });
});

describe("moving a closed trade to another account", () => {
  it("re-judges the account it left", async () => {
    const setup = await newSetup(a, { riskMode: "pct", riskValue: "1" });
    const x2 = await newAccount(a, "1000");
    const x3 = await newAccount(a, "1000");
    // A win of $2000 (200 pips on 1 lot) on 4 December lifts X2 to $3000, so 1% is $30.
    const w = uuidv7();
    await a.put(`/trades/${w}`, tradeBody(x2, { ...withSetup(setup), openedAt: at("2026-12-04", "09:00"), exits: [{ id: uuidv7(), price: "1.1045", size: "1", at: at("2026-12-04", "10:00") }] }));
    // $16 of risk (16 pips on 0.1 lot) on the 5th: inside $30.
    const l = uuidv7();
    await a.put(`/trades/${l}`, tradeBody(x2, { ...withSetup(setup), size: "0.1", openedAt: at("2026-12-05", "09:00") }));
    expect((await a.get(`/trades/${l}`)).body.ruleBreaks).not.toContain("risk_above_limit");

    expect((await edit(a, w, { accountId: x3 })).status).toBe(200);
    // X2 is back to $1000, so 1% is $10 and $16 is over it.
    expect((await a.get(`/trades/${l}`)).body.ruleBreaks).toContain("risk_above_limit");
  });
});

describe("null for a field that cannot be null", () => {
  it("is a 400 in every update body, never a 500", async () => {
    const account = await newAccount(a);
    const setup = await newSetup(a);
    const ruleId = setup.rules[0].id;
    const variant = (await a.post(`/setups/${setup.id}/variants`, { name: "Tight" })).body;
    const instrument = (await a.post("/instruments", { symbol: "NULLTEST", assetClass: "fx", baseCcy: "EUR", quoteCcy: "USD", pipSize: "0.0001", contractSize: "100000", sizeStep: "0.01", pricePrecision: 5 })).body;
    const tag = (await a.post("/tags", { kind: "mood", name: "Null calm" })).body;
    const folder = (await a.post("/folders", { name: "Null folder", filter: {} })).body;
    const tradeId = uuidv7();
    await a.put(`/trades/${tradeId}`, tradeBody(account));
    const nulls: [string, string, Record<string, unknown>][] = [
      ["PATCH", `/accounts/${account}`, { name: null }],
      ["PATCH", `/accounts/${account}`, { accountCurrency: null }],
      ["PATCH", `/accounts/${account}`, { startingBalance: null }],
      ["PATCH", `/accounts/${account}`, { archived: null }],
      ["POST", "/accounts", { name: "x", accountCurrency: "USD", startingBalance: null }],
      ["POST", "/accounts", { name: "x", accountCurrency: "USD", source: null }],
      ["PATCH", `/instruments/${instrument.id}`, { symbol: null }],
      ["PATCH", `/instruments/${instrument.id}`, { assetClass: null }],
      ["PATCH", `/instruments/${instrument.id}`, { quoteCcy: null }],
      ["PATCH", `/instruments/${instrument.id}`, { pipSize: null }],
      ["PATCH", `/instruments/${instrument.id}`, { contractSize: null }],
      ["PATCH", `/instruments/${instrument.id}`, { sizeStep: null }],
      ["PATCH", `/instruments/${instrument.id}`, { pricePrecision: null }],
      ["PATCH", `/setups/${setup.id}`, { name: null }],
      ["PATCH", `/setups/${setup.id}`, { sessions: null }],
      ["PATCH", `/setups/${setup.id}`, { instrumentIds: null }],
      ["PATCH", `/setups/${setup.id}`, { riskMode: null }],
      ["PATCH", `/setups/${setup.id}`, { riskValue: null }],
      ["PATCH", `/setups/${setup.id}`, { archived: null }],
      ["POST", "/setups", { name: "x", riskMode: "pct", riskValue: "1", rules: null }],
      ["POST", `/setups/${setup.id}/rules`, { kind: "entry", text: "x", position: null }],
      ["PATCH", `/setups/${setup.id}/rules/${ruleId}`, { kind: null }],
      ["PATCH", `/setups/${setup.id}/rules/${ruleId}`, { text: null }],
      ["POST", `/setups/${setup.id}/variants`, { name: "x", parentVariantId: null }],
      ["POST", `/setups/${setup.id}/variants`, { name: "x", decideAfterTrades: null }],
      ["POST", `/setups/${setup.id}/variants`, { name: "x", ruleChanges: null }],
      ["POST", `/setups/${setup.id}/variants`, { name: "x", ruleChanges: [{ id: null, action: "add", kind: "entry", text: "y", position: 1 }] }],
      ["PATCH", `/variants/${variant.id}`, { name: null }],
      ["PATCH", `/variants/${variant.id}`, { status: null }],
      ["PATCH", `/variants/${variant.id}`, { decideAfterTrades: null }],
      ["PATCH", `/variants/${variant.id}`, { ruleChanges: null }],
      ["PATCH", `/tags/${tag.id}`, { name: null }],
      ["PATCH", `/folders/${folder.id}`, { name: null }],
      ["PATCH", `/folders/${folder.id}`, { filter: null }],
      ["PUT", `/trades/${uuidv7()}`, tradeBody(account, { commission: null })],
      ["PUT", `/trades/${uuidv7()}`, tradeBody(account, { swapFunding: null })],
      ["PUT", `/trades/${uuidv7()}`, tradeBody(account, { tagIds: null })],
      ["PUT", `/trades/${uuidv7()}`, tradeBody(account, { ruleChecks: null })],
      ["POST", `/trades/${tradeId}/screenshots/upload-url`, { id: uuidv7(), contentType: "image/png", bytes: 10, position: null }],
      ["DELETE", "/me", { password: null }],
    ];
    const answers = [];
    for (const [method, path, body] of nulls) {
      const res = method === "PATCH" ? await a.patch(path, body) : method === "POST" ? await a.post(path, body) : method === "PUT" ? await a.put(path, body) : await a.del(path, undefined, body);
      answers.push([method, path, JSON.stringify(body).slice(0, 60), res.status]);
    }
    expect(answers.filter((x) => x[3] !== 400)).toEqual([]);
  });
});

describe("tampered cursors", () => {
  const encode = (v: unknown) => Buffer.from(JSON.stringify(v)).toString("base64url");
  it("are a 400 bad_cursor on every paged endpoint", async () => {
    const account = await newAccount(a);
    const tampered = [encode(["not a date", "not a uuid"]), encode([1, 2, 3]), encode({ x: 1 }), encode(["2026-12-10T09:00:00.000Z", 5]), encode(["nonsense", 99999999999, "x"]), "%%%"];
    const paths = ["/trades", "/accounts", `/accounts/${account}/transactions`, "/setups", "/tags", "/folders", "/sync"];
    const answers = [];
    for (const path of paths) {
      for (const cursor of tampered) {
        const res = await a.get(`${path}?${path === "/sync" ? "since" : "cursor"}=${encodeURIComponent(cursor)}`);
        answers.push([path, cursor, res.status, res.body?.code]);
      }
    }
    expect(answers.filter((x) => x[2] !== 400 || x[3] !== "bad_cursor")).toEqual([]);
  });
});

describe("exits and numbers", () => {
  it("refuses an exit id another trade already uses with 409 exit_id_taken", async () => {
    const account = await newAccount(a);
    const exitId = uuidv7();
    const exit = [{ id: exitId, price: "1.0877", size: "1", at: at("2026-12-10", "10:00") }];
    expect((await a.put(`/trades/${uuidv7()}`, tradeBody(account, { exits: exit }))).status).toBe(201);
    const clash = await a.put(`/trades/${uuidv7()}`, tradeBody(account, { exits: exit }));
    expect(clash.status).toBe(409);
    expect(clash.body.code).toBe("exit_id_taken");
    // Someone else can't take it either, and learns nothing else.
    const other = await newAccount(b);
    const theirs = await b.put(`/trades/${uuidv7()}`, { ...tradeBody(other, { exits: exit }) });
    expect(theirs.body.code).toBe("exit_id_taken");
  });

  it("refuses decimals finer than their column and values whose results would not fit", async () => {
    const account = await newAccount(a);
    const tooFine = [
      { entryPrice: "1.08450000001" },
      { size: "1.000000001" },
      { riskValue: "1.000000001" },
      { commission: "-1.000000001" },
      { exits: [{ id: uuidv7(), price: "1.08770000001", size: "1", at: at("2026-12-10", "10:00") }] },
    ];
    for (const over of tooFine) expect((await a.put(`/trades/${uuidv7()}`, tradeBody(account, over))).status).toBe(400);
    expect((await a.post("/accounts", { name: "x", accountCurrency: "USD", startingBalance: "1.001" })).status).toBe(400);

    // Each value fits its column, but the P&L (price × size × contract size) would not fit a money column.
    const huge = await a.put(
      `/trades/${uuidv7()}`,
      tradeBody(account, { size: "9999999999999999", entryPrice: "99999999999999", stopPrice: "1", exits: [{ id: uuidv7(), price: "1", size: "9999999999999999", at: at("2026-12-10", "10:00") }] }),
    );
    expect(huge.status).toBe(400);
    expect(huge.body.code).toBe("value_out_of_range");
    // An R so large it overflows the r column.
    const tinyRisk = await a.put(`/trades/${uuidv7()}`, tradeBody(account, { stopPrice: "1.08449999", targetPrice: "999999", exits: [] }));
    expect([201, 400]).toContain(tinyRisk.status);
    if (tinyRisk.status === 400) expect(tinyRisk.body.code).toBe("value_out_of_range");
  });

  it("handles a partial exit, closes across two writes with a size-weighted exit price, and reopens", async () => {
    const account = await newAccount(a);
    const id = uuidv7();
    const first = { id: uuidv7(), price: "1.0877", size: "0.5", at: at("2026-12-10", "10:00") };
    const second = { id: uuidv7(), price: "1.0861", size: "0.5", at: at("2026-12-10", "11:00") };
    const partial = await a.put(`/trades/${id}`, tradeBody(account, { exits: [first], notes: "Half off at 2R" }));
    expect(partial.status).toBe(201);
    expect(partial.body).toMatchObject({ status: "open", exitPrice: "1.0877", closedAt: null });
    expect(partial.body.events.map((e: any) => e.kind)).toEqual(["opened", "partial", "note"]);

    const closed = await edit(a, id, { exits: [first, second], stopPrice: "1.0845" });
    expect(closed.status).toBe(200);
    // (1.0877 × 0.5 + 1.0861 × 0.5) / 1; $160 + $80 = $240 on $160 of first risk.
    expect(closed.body).toMatchObject({ status: "closed", exitPrice: "1.0869", grossPnl: "240.00", realizedR: "1.50", closedAt: second.at, result: "win" });
    expect(closed.body.events.map((e: any) => e.kind).sort()).toEqual(["closed", "note", "opened", "partial", "stop_moved"]);
    expect(closed.body.events.find((e: any) => e.kind === "closed").data).toMatchObject({ exitPrice: "1.0869", realizedR: "1.50" });

    const reopened = await edit(a, id, { exits: [] });
    expect(reopened.body).toMatchObject({ status: "open", exitPrice: null, closedAt: null, grossPnl: null, realizedR: null });
    expect(reopened.body.exits).toEqual([]);
  });

  it("leaves tags and rule checks alone when a write leaves them out", async () => {
    const account = await newAccount(a);
    const setup = await newSetup(a);
    const tag = (await a.post("/tags", { kind: "mistake", name: `Early ${uuidv7().slice(-4)}` })).body;
    const id = uuidv7();
    const checks = setup.variants[0].effectiveRules.map((r: any) => ({ setupRuleId: r.setupRuleId, followed: false }));
    await a.put(`/trades/${id}`, tradeBody(account, { ...withSetup(setup), tagIds: [tag.id], ruleChecks: checks }));
    const after = await edit(a, id, { notes: "only a note" });
    expect(after.status).toBe(200);
    expect(after.body.tags.map((t: any) => t.id)).toEqual([tag.id]);
    expect(after.body.ruleChecks.map((c: any) => c.followed)).toEqual([false]);
    expect(after.body.ruleBreaks).toContain("unchecked_rule");
  });
});

describe("instrument specs on the trade", () => {
  it("keeps a trade's P&L when the instrument is edited later, until the trade moves to another instrument", async () => {
    const account = await newAccount(a);
    const own = (
      await a.post("/instruments", { symbol: "MYEURUSD", assetClass: "fx", baseCcy: "EUR", quoteCcy: "USD", pipSize: "0.0001", contractSize: "100000", sizeStep: "0.01", pricePrecision: 5 })
    ).body;
    const id = uuidv7();
    const created = await a.put(`/trades/${id}`, tradeBody(account, { instrumentId: own.id, exits: [{ id: uuidv7(), price: "1.0877", size: "1", at: at("2026-12-10", "10:00") }] }));
    expect(created.body.grossPnl).toBe("320.00");
    expect((await a.patch(`/instruments/${own.id}`, { contractSize: "1000" })).status).toBe(200);
    const noted = await edit(a, id, { notes: "a note, nothing else" });
    expect(noted.body.grossPnl).toBe("320.00");
    expect(noted.body.stopPips).toBe("16.0");

    // Moving it to another instrument and back takes that instrument's specs as they are now.
    await edit(a, id, { instrumentId: instruments.EURUSD });
    const back = await edit(a, id, { instrumentId: own.id });
    expect(back.body.grossPnl).toBe("3.20");
  });
});

describe("exchange rates", () => {
  it("fetches missing rates once, and answers 503 fx_rate_unavailable when there are none", async () => {
    const account = await newAccount(a);
    const usdjpy = (over: Record<string, unknown> = {}) =>
      tradeBody(account, { instrumentId: instruments.USDJPY, entryPrice: "157.250", stopPrice: "157.700", direction: "short", size: "1", openedAt: at("2026-12-03", "14:00"), ...over });
    stub.rates = () => [];
    const before = stub.requests.length;
    const none = await a.put(`/trades/${uuidv7()}`, usdjpy());
    expect(none.status).toBe(503);
    expect(none.body.code).toBe("fx_rate_unavailable");
    expect(stub.requests.slice(before).some((u) => u.pathname === "/v2/rates")).toBe(true);

    stub.rates = (q) => {
      const rows = [];
      for (let d = new Date(`${q.get("from")}T00:00:00Z`); d <= new Date(`${q.get("to")}T00:00:00Z`); d = new Date(d.getTime() + 86_400_000)) {
        for (const quote of q.get("quotes")!.split(",")) rows.push({ date: d.toISOString().slice(0, 10), base: q.get("base"), quote, rate: quote === "JPY" ? 171.875 : 1.1 });
      }
      return rows;
    };
    const ok = await a.put(`/trades/${uuidv7()}`, usdjpy());
    expect(ok.status).toBe(201);
    expect(ok.body.fxRateUsed).toBe("0.0064");
  });
});

describe("re-judging rule breaks", () => {
  it("follows a change of time zone", async () => {
    const account = await newAccount(a);
    const setup = await newSetup(a, { maxTradesPerDay: 1 });
    const late = uuidv7();
    const early = uuidv7();
    // 23:30 and 01:30 in Lagos (different days); 17:30 and 19:30 in New York (one day).
    await a.put(`/trades/${late}`, tradeBody(account, { ...withSetup(setup), openedAt: at("2026-12-01", "22:30") }));
    await a.put(`/trades/${early}`, tradeBody(account, { ...withSetup(setup), openedAt: at("2026-12-02", "00:30") }));
    expect((await a.get(`/trades/${early}`)).body.ruleBreaks).not.toContain("over_max_trades_per_day");
    const settings = (await a.get("/settings")).body;
    expect((await a.put("/settings", { timezone: "America/New_York", displayUnit: settings.displayUnit, baseCurrency: settings.baseCurrency }, { "if-match": String(settings.version) })).status).toBe(200);
    expect((await a.get(`/trades/${early}`)).body.ruleBreaks).toContain("over_max_trades_per_day");
    const now = (await a.get("/settings")).body;
    await a.put("/settings", { timezone: "Africa/Lagos", displayUnit: now.displayUnit, baseCurrency: now.baseCurrency }, { "if-match": String(now.version) });
    expect((await a.get(`/trades/${early}`)).body.ruleBreaks).not.toContain("over_max_trades_per_day");
  });

  it("follows deposits and withdrawals, which move the equity a percent limit is taken from", async () => {
    const account = await newAccount(a, "1000");
    const setup = await newSetup(a, { riskMode: "pct", riskValue: "1" });
    const id = uuidv7();
    // $16 of risk against 1% of $1000.
    await a.put(`/trades/${id}`, tradeBody(account, { ...withSetup(setup), size: "0.1", openedAt: at("2026-12-05", "09:00") }));
    expect((await a.get(`/trades/${id}`)).body.ruleBreaks).toContain("risk_above_limit");
    const deposit = (await a.post(`/accounts/${account}/transactions`, { kind: "deposit", amount: "1000", at: at("2026-12-01", "09:00") })).body;
    expect((await a.get(`/trades/${id}`)).body.ruleBreaks).not.toContain("risk_above_limit");
    await a.post(`/accounts/${account}/transactions`, { kind: "withdrawal", amount: "500", at: at("2026-12-02", "09:00") });
    expect((await a.get(`/trades/${id}`)).body.ruleBreaks).toContain("risk_above_limit");
    expect((await a.del(`/accounts/${account}/transactions/${deposit.id}`)).status).toBe(204);
    expect((await a.get(`/trades/${id}`)).body.ruleBreaks).toContain("risk_above_limit");
  });

  it("re-judges a 2,000-trade account in well under two seconds", async () => {
    const account = await newAccount(a, "100000");
    const setup = await newSetup(a, { riskMode: "pct", riskValue: "1" });
    const template = uuidv7();
    await a.put(`/trades/${template}`, tradeBody(account, { ...withSetup(setup), exits: [{ id: uuidv7(), price: "1.0877", size: "1", at: at("2026-01-01", "10:00") }], openedAt: at("2026-01-01", "09:00") }));
    const [row] = await db.select().from(trades).where(eq(trades.id, template));
    const copies = [];
    for (let i = 1; i < 2000; i++) {
      const opened = new Date(Date.UTC(2026, 0, 1, 9) + i * 3 * 3600_000);
      copies.push({ ...row!, id: uuidv7(), openedAt: opened, closedAt: new Date(opened.getTime() + 3600_000), syncSeq: 0 });
    }
    for (let i = 0; i < copies.length; i += 250) await db.insert(trades).values(copies.slice(i, i + 250));
    const userId = row!.userId;
    const breaks = h.app.get(RuleBreaksService);
    const started = performance.now();
    await db.transaction((tx) => breaks.recompute(userId, { accountIds: [account] }, tx));
    const took = performance.now() - started;
    expect(took).toBeLessThan(2000);
  });
});

describe("daily review replays", () => {
  it("treats the same clientUpdatedAt again as a replay, even without If-Match", async () => {
    const write = { wentWell: "Patient", focus: 4, clientUpdatedAt: nextStamp() };
    const created = await a.put("/reviews/2026-11-20", write);
    expect(created.status).toBe(201);
    const again = await a.put("/reviews/2026-11-20", write);
    expect(again.status).toBe(200);
    expect(again.body).toMatchObject({ version: 1, wentWell: "Patient", clientUpdatedAt: write.clientUpdatedAt });
    const twice = await Promise.all([a.put("/reviews/2026-11-21", write), a.put("/reviews/2026-11-21", write)]);
    expect(twice.map((r) => r.status).sort()).toEqual([200, 201]);
    // A different write without the version is still a conflict.
    expect((await a.put("/reviews/2026-11-20", { wentWell: "Other", clientUpdatedAt: nextStamp() })).status).toBe(409);
  });
});
