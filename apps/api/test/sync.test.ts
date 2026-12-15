import { v7 as uuidv7 } from "uuid";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { DATABASE, type Database } from "../src/db/client.js";
import { fxRates } from "../src/db/schema/index.js";
import { type Client, client, signUpAndSignIn, startHarness, type Harness } from "./harness.js";

/** GET /sync: everything changed or deleted since a cursor, paged, with nothing missed. */
let h: Harness;
let a: Client;
let b: Client;
let eurusd: string;
let stamp = 0;
const nextStamp = () => new Date(Date.UTC(2026, 11, 14) + ++stamp * 1000).toISOString();

beforeAll(async () => {
  h = await startHarness();
  const db = h.app.get<Database>(DATABASE);
  const rows = [];
  for (let d = 1; d <= 14; d++) rows.push({ date: `2026-12-${String(d).padStart(2, "0")}`, base: "EUR", quote: "USD", rate: "1.1" });
  await db.insert(fxRates).values(rows).onConflictDoNothing();
  a = client(h, await signUpAndSignIn(h, "syncer@example.com"));
  b = client(h, await signUpAndSignIn(h, "neighbour@example.com"));
  eurusd = ((await a.get("/instruments")).body as any[]).find((i) => i.symbol === "EURUSD").id;
});
afterAll(async () => {
  await h?.close();
});

/** Every page from `since` until hasMore is false. */
async function syncAll(c: Client, since: string | null, limit?: number) {
  const pages: any[] = [];
  let cursor = since;
  for (;;) {
    const query = [cursor ? `since=${cursor}` : null, limit ? `limit=${limit}` : null].filter(Boolean).join("&");
    const res = await c.get(`/sync${query ? `?${query}` : ""}`);
    expect(res.status).toBe(200);
    pages.push(res.body);
    cursor = res.body.cursor;
    if (!res.body.hasMore) break;
  }
  return { pages, cursor: cursor!, all: (key: string) => pages.flatMap((p) => p[key]), deleted: pages.flatMap((p) => p.deleted) };
}

function tradeBody(accountId: string, over: Record<string, unknown> = {}) {
  return {
    accountId,
    instrumentId: eurusd,
    direction: "long",
    entryPrice: "1.0845",
    stopPrice: "1.0829",
    size: "1",
    openedAt: "2026-12-10T09:00:00.000Z",
    exits: [],
    riskMode: "pct",
    riskValue: "1",
    clientUpdatedAt: nextStamp(),
    ...over,
  };
}

describe("GET /sync", () => {
  let cursor: string;
  const ids = {} as Record<"account" | "transaction" | "setup" | "variant" | "tag" | "folder" | "instrument" | "trade", string>;

  it("sends the settings and the global instruments on a first sync, and nothing of anyone else's", async () => {
    const first = await syncAll(a, null);
    expect(first.pages[0].settings).toMatchObject({ timezone: "Africa/Lagos" });
    expect(first.all("instruments").map((i: any) => i.symbol)).toContain("EURUSD");
    expect(first.all("trades")).toEqual([]);
    cursor = first.cursor;
    // Nothing changed: an empty answer, the same place.
    const again = (await a.get(`/sync?since=${cursor}`)).body;
    expect(again).toMatchObject({ hasMore: false, trades: [], accounts: [], instruments: [], settings: null, deleted: [] });
  });

  it("sends every kind of thing created, whole", async () => {
    ids.account = (await a.post("/accounts", { name: "Main", accountCurrency: "USD", startingBalance: "10000" })).body.id;
    ids.transaction = (await a.post(`/accounts/${ids.account}/transactions`, { kind: "deposit", amount: "500", at: "2026-12-01T09:00:00.000Z" })).body.id;
    const setup = (await a.post("/setups", { name: "Breakout", riskMode: "amount", riskValue: "1000", rules: [{ kind: "entry", text: "Retest" }] })).body;
    ids.setup = setup.id;
    ids.variant = (await a.post(`/setups/${setup.id}/variants`, { name: "Tight" })).body.id;
    ids.tag = (await a.post("/tags", { kind: "mistake", name: "Early" })).body.id;
    ids.folder = (await a.post("/folders", { name: "Wins", filter: { result: "win" } })).body.id;
    ids.instrument = (
      await a.post("/instruments", { symbol: "MYGOLD", assetClass: "metal", baseCcy: "XAU", quoteCcy: "USD", pipSize: "0.01", contractSize: "100", sizeStep: "0.01", pricePrecision: 2 })
    ).body.id;
    ids.trade = uuidv7();
    const t = await a.put(
      `/trades/${ids.trade}`,
      tradeBody(ids.account, {
        setupId: setup.id,
        riskMode: undefined,
        riskValue: undefined,
        tagIds: [ids.tag],
        ruleChecks: [{ setupRuleId: setup.rules[0].id, followed: true }],
        exits: [{ id: uuidv7(), price: "1.0877", size: "1", at: "2026-12-10T10:00:00.000Z" }],
      }),
    );
    expect(t.status).toBe(201);
    await a.put("/reviews/2026-12-10", { wentWell: "Waited", clientUpdatedAt: nextStamp() });
    await a.put("/settings", { timezone: "Africa/Lagos", displayUnit: "money", baseCurrency: "USD" }, { "if-match": "1" });
    await b.post("/accounts", { name: "Not yours", accountCurrency: "USD", startingBalance: "1" });

    const got = await syncAll(a, cursor);
    expect(got.all("accounts").map((x: any) => x.id)).toEqual([ids.account]);
    expect(got.all("accounts")[0]).toMatchObject({ equity: "10820.00", deposits: "500.00", closedTrades: 1 });
    expect(got.all("transactions").map((x: any) => x.id)).toEqual([ids.transaction]);
    const setups = got.all("setups");
    expect(setups.map((x: any) => x.id)).toEqual([ids.setup]);
    expect(setups[0].variants.map((v: any) => v.id)).toContain(ids.variant);
    expect(setups[0].variants[0].effectiveRules).toHaveLength(1);
    expect(got.all("tags").map((x: any) => x.id)).toEqual([ids.tag]);
    expect(got.all("folders")).toMatchObject([{ id: ids.folder, trades: 1 }]);
    expect(got.all("instruments").map((x: any) => x.id)).toEqual([ids.instrument]);
    const [trade] = got.all("trades");
    expect(trade).toMatchObject({ id: ids.trade, status: "closed", tags: [{ id: ids.tag }], setupName: "Breakout" });
    expect(trade.exits).toHaveLength(1);
    expect(trade.ruleChecks).toHaveLength(1);
    expect(trade.events.length).toBeGreaterThan(0);
    expect(got.all("reviews")).toMatchObject([{ date: "2026-12-10", wentWell: "Waited", day: { trades: 1 } }]);
    expect(got.pages.at(-1).settings).toMatchObject({ displayUnit: "money" });
    expect(got.deleted).toEqual([]);
    cursor = got.cursor;
  });

  it("sends what changed, including names shown on trades and a child's parent", async () => {
    await a.patch(`/tags/${ids.tag}`, { name: "Too early" });
    const tag = await syncAll(a, cursor);
    expect(tag.all("tags").map((s: any) => s.name)).toEqual(["Too early"]);
    // The trade carries its tags' names, so it comes again.
    expect(tag.all("trades")).toMatchObject([{ id: ids.trade, tags: [{ name: "Too early" }] }]);
    expect(tag.all("setups")).toHaveLength(1);
    cursor = tag.cursor;

    await a.patch(`/setups/${ids.setup}`, { name: "Breakout v2" });
    const got = await syncAll(a, cursor);
    expect(got.all("setups").map((s: any) => s.name)).toEqual(["Breakout v2"]);
    expect(got.all("trades")).toMatchObject([{ id: ids.trade, setupName: "Breakout v2" }]);
    // A changed trade moves the totals on every account and setup, so those come with it.
    expect(got.all("accounts").map((x: any) => x.id)).toEqual([ids.account]);
    cursor = got.cursor;

    const changed = await a.patch(`/variants/${ids.variant}`, { ruleChanges: [{ action: "add", kind: "entry", text: "Only on Tuesdays", position: 2 }] });
    expect(changed.body).toMatchObject({ ruleChanges: [{ text: "Only on Tuesdays" }] });
    const variant = await syncAll(a, cursor);
    expect(variant.all("setups").map((s: any) => s.id)).toEqual([ids.setup]);
    cursor = variant.cursor;

    const current = (await a.get(`/accounts/${ids.account}`)).body;
    await a.patch(`/accounts/${ids.account}`, { name: "Main account" }, { "if-match": String(current.version) });
    await a.patch(`/instruments/${ids.instrument}`, { pipSize: "0.1" });
    await a.put("/reviews/2026-12-10", { wentWell: "Waited longer", clientUpdatedAt: nextStamp() }, { "if-match": "1" });
    const more = await syncAll(a, cursor);
    expect(more.all("accounts").map((x: any) => x.name)).toEqual(["Main account"]);
    expect(more.all("instruments").map((x: any) => x.pipSize)).toEqual(["0.1"]);
    expect(more.all("reviews").map((x: any) => x.wentWell)).toEqual(["Waited longer"]);
    expect(more.all("trades").map((x: any) => x.accountName ?? x.id)).toHaveLength(1);
    cursor = more.cursor;
  });

  it("lists what was deleted, and resends what a delete changed", async () => {
    const spare = (await a.post("/setups", { name: "Spare", riskMode: "pct", riskValue: "1" })).body.id;
    const spareFolder = (await a.post("/folders", { name: "Spare", filter: {} })).body.id;
    const spareTrade = uuidv7();
    await a.put(`/trades/${spareTrade}`, tradeBody(ids.account, { openedAt: "2026-12-11T09:00:00.000Z" }));
    cursor = (await syncAll(a, cursor)).cursor;

    expect((await a.del(`/accounts/${ids.account}/transactions/${ids.transaction}`)).status).toBe(204);
    expect((await a.del(`/tags/${ids.tag}`)).status).toBe(204);
    expect((await a.del(`/folders/${spareFolder}`)).status).toBe(204);
    expect((await a.del(`/setups/${spare}`)).body.outcome).toBe("deleted");
    expect((await a.del(`/trades/${spareTrade}`, { "if-match": "1" })).status).toBe(204);
    const got = await syncAll(a, cursor);
    const deleted = got.deleted.map((d: any) => `${d.type}:${d.id}`).sort();
    expect(deleted).toEqual([`folder:${spareFolder}`, `setup:${spare}`, `tag:${ids.tag}`, `trade:${spareTrade}`, `transaction:${ids.transaction}`].sort());
    // The account's equity lost the deposit; the tagged trade lost its tag.
    expect(got.all("accounts")).toMatchObject([{ id: ids.account, deposits: "0.00" }]);
    expect(got.all("trades")).toMatchObject([{ id: ids.trade, tags: [] }]);
    cursor = got.cursor;
  });

  it("pages a large first sync, and the pages add up to one big answer", async () => {
    const whole = await syncAll(a, null);
    const paged = await syncAll(a, null, 2);
    expect(paged.pages.length).toBeGreaterThan(2);
    expect(paged.pages.slice(0, -1).every((p) => p.hasMore)).toBe(true);
    const latest = (s: Awaited<ReturnType<typeof syncAll>>, key: string) => {
      const byId = new Map<string, any>();
      for (const x of s.all(key)) byId.set(x.id, x);
      return [...byId.values()].sort((x, y) => x.id.localeCompare(y.id));
    };
    for (const key of ["trades", "accounts", "transactions", "setups", "tags", "folders", "instruments", "reviews"]) {
      expect(latest(paged, key)).toEqual(latest(whole, key));
    }
    // The global instruments come once, on the first page.
    expect(paged.pages[0].instruments.length).toBeGreaterThan(1);
    expect(paged.pages.slice(1).flatMap((p) => p.instruments).filter((i: any) => i.userId == null && i.id !== ids.instrument)).toEqual([]);
  });

  it("misses nothing written while it reads", async () => {
    const account = (await a.post("/accounts", { name: "Busy", accountCurrency: "USD", startingBalance: "10000" })).body.id;
    let since = (await syncAll(a, null)).cursor;
    const written = Array.from({ length: 40 }, () => uuidv7());
    const notes = new Map<string, string>();
    const seen = new Map<string, string>();
    let writing = true;
    const writer = (async () => {
      // Four at a time, each created then edited.
      for (let i = 0; i < written.length; i += 4) {
        await Promise.all(
          written.slice(i, i + 4).map(async (id, j) => {
            const opened = new Date(Date.UTC(2026, 11, 1 + ((i + j) % 12), 9)).toISOString();
            await a.put(`/trades/${id}`, tradeBody(account, { openedAt: opened, notes: "first" }));
            const res = await a.put(`/trades/${id}`, tradeBody(account, { openedAt: opened, notes: `second ${id}` }), { "if-match": "1" });
            expect(res.status).toBe(200);
            notes.set(id, `second ${id}`);
          }),
        );
      }
      writing = false;
    })();
    const reader = (async () => {
      while (writing) {
        const got = await syncAll(a, since, 3);
        for (const t of got.all("trades")) seen.set(t.id, t.notes);
        since = got.cursor;
      }
    })();
    await Promise.all([writer, reader]);
    const last = await syncAll(a, since, 3);
    for (const t of last.all("trades")) seen.set(t.id, t.notes);
    for (const id of written) expect(seen.get(id)).toBe(notes.get(id));
  });

  it("refuses a cursor it did not make", async () => {
    for (const since of ["abc", Buffer.from(JSON.stringify(["x", 1])).toString("base64url"), Buffer.from(JSON.stringify([-1, ""])).toString("base64url")]) {
      const res = await a.get(`/sync?since=${since}`);
      expect(res.status).toBe(400);
      expect(res.body.code).toBe("bad_cursor");
    }
  });
});
