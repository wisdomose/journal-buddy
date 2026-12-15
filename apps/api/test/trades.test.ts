import { readFileSync } from "node:fs";
import { v7 as uuidv7 } from "uuid";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { DATABASE, type Database } from "../src/db/client.js";
import { fxRates } from "../src/db/schema/index.js";
import { type Client, client, signUpAndSignIn, startHarness, type Harness } from "./harness.js";

/**
 * PUT /trades/{id} and the trade list, against the real app and Postgres. Derived fields are held to
 * spec/calc-cases (the same inputs, the same expected values).
 */
const cases = (file: string) =>
  (JSON.parse(readFileSync(new URL(`../../../spec/calc-cases/${file}`, import.meta.url), "utf8")) as { cases: { name: string; input: any; expected: any }[] }).cases;
const pnlCase = (prefix: string) => cases("pnl.json").find((c) => c.name.startsWith(prefix))!;
const rCase = (prefix: string) => cases("r-multiples.json").find((c) => c.name.startsWith(prefix))!;
const pipsCase = (prefix: string) => cases("pips.json").find((c) => c.name.startsWith(prefix))!;

let h: Harness;
let db: Database;
let a: Client;
let b: Client;
let instruments: Record<string, string>;
let account: string;
let setup: any;

const at = (day: string, time: string) => `${day}T${time}:00.000Z`;
let stamp = 0;
/** A clientUpdatedAt that moves forward with every write. */
const nextStamp = () => new Date(Date.UTC(2026, 11, 14, 0, 0, 0) + ++stamp * 1000).toISOString();

function body(over: Record<string, unknown> = {}) {
  return {
    accountId: account,
    instrumentId: instruments.EURUSD,
    setupId: setup.id,
    direction: "long",
    entryPrice: "1.08450",
    stopPrice: "1.08290",
    targetPrice: "1.08866",
    size: "1.20",
    openedAt: at("2026-12-10", "08:30"),
    exits: [],
    ruleChecks: setup.variants[0].effectiveRules.map((r: any) => ({ setupRuleId: r.setupRuleId, variantRuleChangeId: r.variantRuleChangeId, followed: true })),
    clientUpdatedAt: nextStamp(),
    ...over,
  };
}

beforeAll(async () => {
  h = await startHarness();
  db = h.app.get<Database>(DATABASE);
  a = client(h, await signUpAndSignIn(h, "trader@example.com"));
  b = client(h, await signUpAndSignIn(h, "intruder@example.com"));
  // EUR-based rows: 1 EUR = 1.1 USD = 171.875 JPY, so 1 JPY = 0.0064 USD (the pnl case's rate).
  const rows = [];
  for (let d = 1; d <= 14; d++) {
    const date = `2026-12-${String(d).padStart(2, "0")}`;
    rows.push({ date, base: "EUR", quote: "USD", rate: "1.1" }, { date, base: "EUR", quote: "JPY", rate: "171.875" });
  }
  await db.insert(fxRates).values(rows).onConflictDoNothing();
  instruments = Object.fromEntries(((await a.get("/instruments")).body as any[]).map((i) => [i.symbol, i.id]));
  account = (await a.post("/accounts", { name: "IC Markets · Raw", accountCurrency: "USD", startingBalance: "40000" })).body.id;
  setup = (
    await a.post("/setups", {
      name: "London breakout",
      riskMode: "pct",
      riskValue: "0.5",
      rules: [
        { kind: "entry", text: "Mark the Asia range" },
        { kind: "entry", text: "Enter on the retest" },
      ],
    })
  ).body;
});
afterAll(async () => {
  await h?.close();
});

describe("PUT /trades/{id}", () => {
  const id = uuidv7();

  it("creates a trade and computes every derived field from the calculation module", async () => {
    const pnl = pnlCase("EURUSD long, USD account");
    const r = rCase("EURUSD long closed in profit");
    const pips = pipsCase("EURUSD long");
    const res = await a.put(`/trades/${id}`, body({
      exits: [{ id: uuidv7(), price: pnl.input.exits[0].price, size: pnl.input.exits[0].size, at: at("2026-12-10", "10:08") }],
      commission: pnl.input.commission,
      swapFunding: pnl.input.swap_funding,
      notes: "Patient retest of the range",
    }));
    expect(res.status).toBe(201);
    expect(res.headers.get("etag")).toBe('"1"');
    const t = res.body;
    expect(t).toMatchObject({
      status: "closed",
      version: 1,
      symbol: "EURUSD",
      setupName: "London breakout",
      variantKey: "A",
      session: "london",
      tradingDay: "2026-12-10",
      fxRateUsed: "1",
      stopPriceInitial: "1.0829",
      exitPrice: "1.087",
      grossPnl: pnl.expected.gross_pnl,
      netPnl: pnl.expected.net_pnl,
      plannedR: r.expected.planned_r,
      realizedR: r.expected.realized_r,
      stopPips: pips.expected.stop_pips,
      targetPips: pips.expected.target_pips,
      resultPips: pips.expected.result_pips,
      riskAmount: "192.00",
      result: "win",
      ruleBreaks: [],
      closedAt: "2026-12-10T10:08:00.000Z",
    });
    expect(t.ruleChecks.map((c: any) => [c.text, c.followed])).toEqual([
      ["Mark the Asia range", true],
      ["Enter on the retest", true],
    ]);
    expect(t.events.map((e: any) => e.kind)).toEqual(["opened", "closed", "note"]);
  });

  it("treats the same clientUpdatedAt again as a replay: 200, nothing changed", async () => {
    const before = (await a.get(`/trades/${id}`)).body;
    const res = await a.put(`/trades/${id}`, { ...body(), clientUpdatedAt: before.clientUpdatedAt });
    expect(res.status).toBe(200);
    expect(res.body.version).toBe(1);
    expect(res.body.netPnl).toBe(before.netPnl);
  });

  it("answers an update without If-Match, or with an old version, with 409 and the server copy", async () => {
    const changed = body({ notes: "edited" });
    const none = await a.put(`/trades/${id}`, changed);
    expect(none.status).toBe(409);
    expect(none.body).toMatchObject({ code: "version_conflict", current: { id, version: 1 } });
    expect(none.headers.get("content-type")).toContain("application/problem+json");
    const stale = await a.put(`/trades/${id}`, changed, { "if-match": '"0"' });
    expect(stale.status).toBe(409);
    expect(stale.body.current.notes).toBe("Patient retest of the range");
  });

  it("records a moved stop without changing R, which stays on the first stop", async () => {
    const current = (await a.get(`/trades/${id}`)).body;
    const res = await a.put(
      `/trades/${id}`,
      body({
        stopPrice: "1.08450",
        exits: current.exits,
        commission: current.commission,
        swapFunding: current.swapFunding,
        notes: current.notes,
      }),
      { "if-match": String(current.version) },
    );
    expect(res.status).toBe(200);
    expect(res.body).toMatchObject({ version: 2, stopPrice: "1.0845", stopPriceInitial: "1.0829", plannedR: "2.60", realizedR: "1.56" });
    expect(res.body.events.find((e: any) => e.kind === "stop_moved").data).toEqual({ from: "1.0829", to: "1.0845" });
  });

  it("converts money through a cross rate (USDJPY in a USD account)", async () => {
    const pnl = pnlCase("USDJPY short stopped out");
    const r = rCase("USDJPY short stopped out");
    const res = await a.put(`/trades/${uuidv7()}`, body({
      instrumentId: instruments.USDJPY,
      direction: "short",
      entryPrice: "157.250",
      stopPrice: "157.700",
      targetPrice: "156.350",
      size: "0.86",
      openedAt: at("2026-12-03", "14:00"),
      exits: [{ id: uuidv7(), price: "157.700", size: "0.86", at: at("2026-12-03", "15:00") }],
      commission: pnl.input.commission,
      swapFunding: pnl.input.swap_funding,
    }));
    expect(res.status).toBe(201);
    expect(res.body).toMatchObject({
      fxRateUsed: pnl.input.rate,
      grossPnl: pnl.expected.gross_pnl,
      netPnl: pnl.expected.net_pnl,
      plannedR: r.expected.planned_r,
      realizedR: r.expected.realized_r,
      result: "loss",
      session: "overlap",
    });
  });

  it("refuses a size off the step, a trade with no setup and no risk, and someone else's account", async () => {
    expect((await a.put(`/trades/${uuidv7()}`, body({ size: "1.205" }))).body.code).toBe("size_off_step");
    const noSetup = await a.put(`/trades/${uuidv7()}`, body({ setupId: null, ruleChecks: undefined }));
    expect(noSetup.status).toBe(400);
    expect(noSetup.body.code).toBe("risk_required");
    const withRisk = await a.put(`/trades/${uuidv7()}`, body({ setupId: null, ruleChecks: undefined, riskMode: "pct", riskValue: "0.5", openedAt: at("2026-11-02", "09:00") }));
    expect(withRisk.status).toBe(201);
    expect(withRisk.body).toMatchObject({ setupId: null, riskMode: "pct", riskValue: "0.5", ruleChecks: [], ruleBreaks: [] });
    expect((await b.put(`/trades/${uuidv7()}`, body())).body.code).toBe("unknown_account");
  });

  it("keeps another user's trade invisible and untouchable", async () => {
    expect((await b.get(`/trades/${id}`)).status).toBe(404);
    expect((await b.put(`/trades/${id}`, body(), { "if-match": "2" })).status).toBe(404);
    expect((await b.del(`/trades/${id}`)).status).toBe(404);
    expect((await b.get("/trades")).body.items).toEqual([]);
    expect((await a.get(`/trades/${id}`)).body.version).toBe(2);
  });
});

describe("rule breaks", () => {
  let strict: any;
  const ids = { first: uuidv7(), second: uuidv7(), loss: uuidv7(), afterLoss: uuidv7() };
  const checksFor = (s: any) => s.variants[0].effectiveRules.map((r: any) => ({ setupRuleId: r.setupRuleId, followed: true }));

  beforeAll(async () => {
    strict = (
      await a.post("/setups", {
        name: "Strict",
        riskMode: "amount",
        riskValue: "500",
        maxTradesPerDay: 1,
        cooloffMinutes: 30,
        rules: [{ kind: "entry", text: "Only with the trend" }],
      })
    ).body;
  });

  it("marks the second trade of a day and clears it when the first moves to another day", async () => {
    const s = { setupId: strict.id, ruleChecks: checksFor(strict) };
    await a.put(`/trades/${ids.first}`, body({ ...s, openedAt: at("2026-12-08", "09:00") }));
    const second = await a.put(`/trades/${ids.second}`, body({ ...s, openedAt: at("2026-12-08", "11:00") }));
    expect(second.body.ruleBreaks).toEqual(["over_max_trades_per_day"]);

    const first = (await a.get(`/trades/${ids.first}`)).body;
    const moved = await a.put(`/trades/${ids.first}`, body({ ...s, openedAt: at("2026-12-07", "09:00") }), { "if-match": String(first.version) });
    expect(moved.status).toBe(200);
    const after = (await a.get(`/trades/${ids.second}`)).body;
    expect(after.ruleBreaks).toEqual([]);
    // Recomputing another trade's breaks is not an edit: its version stays.
    expect(after.version).toBe(1);
  });

  it("marks a trade in the cool-off after a loss, and clears it when that loss becomes a win", async () => {
    const s = { setupId: strict.id, ruleChecks: checksFor(strict) };
    const exit = uuidv7();
    await a.put(`/trades/${ids.loss}`, body({ ...s, openedAt: at("2026-12-09", "08:00"), exits: [{ id: exit, price: "1.08290", size: "1.20", at: at("2026-12-09", "09:00") }] }));
    const after = await a.put(`/trades/${ids.afterLoss}`, body({ ...s, openedAt: at("2026-12-09", "09:10"), ruleChecks: [] }));
    expect(after.body.ruleBreaks).toEqual(["unchecked_rule", "over_max_trades_per_day", "in_cooloff"]);

    const loss = (await a.get(`/trades/${ids.loss}`)).body;
    await a.put(`/trades/${ids.loss}`, body({ ...s, openedAt: at("2026-12-09", "08:00"), exits: [{ id: exit, price: "1.08700", size: "1.20", at: at("2026-12-09", "09:00") }] }), {
      "if-match": String(loss.version),
    });
    expect((await a.get(`/trades/${ids.afterLoss}`)).body.ruleBreaks).toEqual(["unchecked_rule", "over_max_trades_per_day"]);
  });

  it("drops the breaks a deleted trade caused", async () => {
    const loss = (await a.get(`/trades/${ids.loss}`)).body;
    expect((await a.del(`/trades/${ids.loss}`, { "if-match": "1" })).status).toBe(409);
    expect((await a.del(`/trades/${ids.loss}`, { "if-match": String(loss.version) })).status).toBe(204);
    expect((await a.get(`/trades/${ids.loss}`)).status).toBe(404);
    expect((await a.get(`/trades/${ids.afterLoss}`)).body.ruleBreaks).toEqual(["unchecked_rule"]);
  });

  it("re-judges risk when the setup's limit changes", async () => {
    await a.patch(`/setups/${strict.id}`, { riskValue: "100" });
    expect((await a.get(`/trades/${ids.second}`)).body.ruleBreaks).toEqual(["risk_above_limit"]);
    await a.patch(`/setups/${strict.id}`, { riskValue: "500" });
    expect((await a.get(`/trades/${ids.second}`)).body.ruleBreaks).toEqual([]);
  });
});

describe("GET /trades", () => {
  it("filters by result, session, setup, rule broken, date range and notes, with a summary", async () => {
    const wins = await a.get("/trades?result=win");
    expect(wins.body.items.every((t: any) => t.result === "win")).toBe(true);
    expect(wins.body.summary).toMatchObject({ trades: wins.body.items.length, wins: wins.body.items.length, losses: 0, winRate: "100.0" });

    const broken = await a.get("/trades?ruleBroken=true");
    expect(broken.body.items.map((t: any) => t.ruleBreaks.length > 0)).not.toContain(false);
    expect(broken.body.items.length).toBeGreaterThan(0);

    expect((await a.get(`/trades?setupId=${setup.id}&session=overlap`)).body.items.map((t: any) => t.symbol)).toEqual(["USDJPY"]);
    expect((await a.get("/trades?from=2026-12-03&to=2026-12-03")).body.items.map((t: any) => t.symbol)).toEqual(["USDJPY"]);
    expect((await a.get(`/trades?q=${encodeURIComponent("retest")}`)).body.items).toHaveLength(1);
    expect((await a.get(`/trades?instrumentId=${instruments.USDJPY},${instruments.EURUSD}&accountId=${account}`)).body.items.length).toBeGreaterThan(1);
  });

  it("pages newest first with a cursor", async () => {
    const all = (await a.get("/trades?limit=200")).body.items.map((t: any) => t.id);
    const seen: string[] = [];
    let cursor: string | null = null;
    do {
      const page: any = (await a.get(`/trades?limit=2${cursor ? `&cursor=${cursor}` : ""}`)).body;
      seen.push(...page.items.map((t: any) => t.id));
      cursor = page.nextCursor;
    } while (cursor);
    expect(seen).toEqual(all);
    const opened = (await a.get("/trades?limit=200")).body.items.map((t: any) => t.openedAt);
    expect([...opened].sort().reverse()).toEqual(opened);
    expect((await a.get("/trades?cursor=nonsense")).body.code).toBe("bad_cursor");
  });

  it("filters by tag and by a folder's saved filter", async () => {
    const tag = (await a.post("/tags", { kind: "mistake", name: "Moved stop" })).body;
    const t = (await a.get("/trades?session=overlap")).body.items[0];
    await a.put(
      `/trades/${t.id}`,
      body({
        instrumentId: t.instrumentId,
        direction: t.direction,
        entryPrice: t.entryPrice,
        stopPrice: t.stopPrice,
        targetPrice: t.targetPrice,
        size: t.size,
        openedAt: t.openedAt,
        exits: t.exits,
        commission: t.commission,
        swapFunding: t.swapFunding,
        tagIds: [tag.id],
      }),
      { "if-match": String(t.version) },
    );
    const tagged = (await a.get(`/trades?tagId=${tag.id}`)).body.items;
    expect(tagged.map((x: any) => x.id)).toEqual([t.id]);
    expect(tagged[0].tags).toEqual([{ id: tag.id, kind: "mistake", name: "Moved stop" }]);

    const folder = (await a.post("/folders", { name: "Losses", filter: { result: "loss" } })).body;
    expect(folder.trades).toBe(1);
    expect((await a.get(`/trades?folderId=${folder.id}`)).body.items.map((x: any) => x.id)).toEqual([t.id]);
    expect((await b.get(`/trades?folderId=${folder.id}`)).status).toBe(404);
  });
});
