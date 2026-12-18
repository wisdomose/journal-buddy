import { eq, sql } from "drizzle-orm";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { DATABASE, type Database } from "../src/db/client.js";
import {
  dailyReviews,
  instruments,
  setupRules,
  setups,
  setupVariants,
  tradeRuleChecks,
  trades,
  tradingAccounts,
  user,
  variantRuleChanges,
} from "../src/db/schema/index.js";
import { getJson, signUpAndSignIn, startHarness, type Harness } from "./harness.js";

/** The journal schema's rules that only the database enforces, and the instruments seed. */
let h: Harness;
let db: Database;
let token: string;
let otherToken: string;
let userId: string;

const EURUSD = "01a27a85-a04d-71fe-a764-bafae74bd4ed";
/** The instrument specs a trade carries (its own copy, PLAN.md §6). */
const EURUSD_SPECS = { pipSize: "0.0001", contractSize: "100000", sizeStep: "0.01", pricePrecision: 5, baseCcy: "EUR", quoteCcy: "USD" };

/** The Postgres error behind a failed Drizzle query (constraint name, code). */
async function pgError(query: Promise<unknown>): Promise<{ code?: string; constraint?: string }> {
  try {
    await query;
  } catch (error) {
    const cause = (error as { cause?: { code?: string; constraint?: string } }).cause;
    return { code: cause?.code, constraint: cause?.constraint };
  }
  throw new Error("expected the query to fail");
}

beforeAll(async () => {
  h = await startHarness();
  db = h.app.get<Database>(DATABASE);
  token = await signUpAndSignIn(h, "schema@example.com");
  otherToken = await signUpAndSignIn(h, "other@example.com");
  userId = (await db.select({ id: user.id }).from(user).where(eq(user.email, "schema@example.com")))[0]!.id;
});
afterAll(async () => {
  await h?.close();
});

describe("instruments seed and GET /api/v1/instruments", () => {
  it("lists the 20 global instruments with conventional specs, each marked for a broker check", async () => {
    const { res, body } = await getJson(h, "/api/v1/instruments", { authorization: `Bearer ${token}` });
    expect(res.status).toBe(200);
    const list = body as Record<string, unknown>[];
    expect(list.map((i) => i.symbol)).toEqual([
      "AUDUSD", "BTCUSDT", "ETHUSDT", "EURGBP", "EURJPY", "EURUSD", "GBPCAD", "GBPJPY", "GBPUSD", "GER40", "NAS100",
      "NZDUSD", "SOLUSDT", "SPX500", "US30", "USDCAD", "USDCHF", "USDJPY", "XAGUSD", "XAUUSD",
    ]);
    expect(list.every((i) => i.needsBrokerCheck === true && i.scope === "global")).toBe(true);
    const bySymbol = Object.fromEntries(list.map((i) => [i.symbol, i]));
    expect(bySymbol.EURUSD).toMatchObject({ id: EURUSD, assetClass: "fx", baseCcy: "EUR", quoteCcy: "USD", pipSize: "0.0001", contractSize: "100000", sizeStep: "0.01", pricePrecision: 5 });
    expect(bySymbol.USDJPY).toMatchObject({ pipSize: "0.01", pricePrecision: 3 });
    expect(bySymbol.XAUUSD).toMatchObject({ assetClass: "metal", pipSize: "0.1", contractSize: "100" });
    expect(bySymbol.NAS100).toMatchObject({ assetClass: "index", baseCcy: null, quoteCcy: "USD", sizeStep: "0.1" });
    expect(bySymbol.BTCUSDT).toMatchObject({ assetClass: "crypto", baseCcy: "BTC", quoteCcy: "USDT", sizeStep: "0.001" });
  });

  it("shows a user's own row in place of the global one, to that user only", async () => {
    await db.insert(instruments).values({
      userId, symbol: "EURUSD", assetClass: "fx", baseCcy: "EUR", quoteCcy: "USD",
      pipSize: "0.0001", contractSize: "100000", sizeStep: "0.001", pricePrecision: 5,
    });
    const mine = await getJson(h, "/api/v1/instruments", { authorization: `Bearer ${token}` });
    const theirs = await getJson(h, "/api/v1/instruments", { authorization: `Bearer ${otherToken}` });
    expect(mine.body).toHaveLength(20);
    expect(mine.body.find((i: any) => i.symbol === "EURUSD")).toMatchObject({ scope: "user", sizeStep: "0.001", needsBrokerCheck: false });
    expect(theirs.body.find((i: any) => i.symbol === "EURUSD")).toMatchObject({ scope: "global", id: EURUSD, sizeStep: "0.01" });
  });

  it("allows one global row and one row per user for a symbol", async () => {
    const spec = { assetClass: "fx" as const, baseCcy: "EUR", quoteCcy: "USD", pipSize: "0.0001", contractSize: "100000", sizeStep: "0.01", pricePrecision: 5 };
    expect(await pgError(db.insert(instruments).values({ symbol: "EURUSD", ...spec }))).toMatchObject({ constraint: "instruments_global_symbol_uq" });
    expect(await pgError(db.insert(instruments).values({ userId, symbol: "EURUSD", ...spec }))).toMatchObject({ constraint: "instruments_user_symbol_uq" });
  });

  it("needs a session", async () => {
    expect((await getJson(h, "/api/v1/instruments")).res.status).toBe(401);
  });
});

describe("journal schema", () => {
  let accountId: string;
  let otherAccountId: string;
  let setupId: string;
  let ruleId: string;
  let variantId: string;
  let changeId: string;
  let tradeId: string;

  beforeAll(async () => {
    [{ id: accountId }, { id: otherAccountId }] = await db
      .insert(tradingAccounts)
      .values([
        { userId, name: "FTMO 100k", accountCurrency: "USD", startingBalance: "100000.00" },
        { userId, name: "Personal", accountCurrency: "GBP" },
      ])
      .returning({ id: tradingAccounts.id }) as [{ id: string }, { id: string }];
    [{ id: setupId }] = await db.insert(setups).values({ userId, name: "London breakout", riskMode: "pct", riskValue: "0.5", sessions: ["london"] }).returning({ id: setups.id }) as [{ id: string }];
    [{ id: ruleId }] = await db.insert(setupRules).values({ userId, setupId, kind: "entry", text: "Asian range under 30 pips", position: 1 }).returning({ id: setupRules.id }) as [{ id: string }];
    [{ id: variantId }] = await db.insert(setupVariants).values({ userId, setupId, key: "A", name: "Base", status: "main" }).returning({ id: setupVariants.id }) as [{ id: string }];
    [{ id: changeId }] = await db
      .insert(variantRuleChanges)
      .values({ userId, variantId, action: "add", kind: "entry", text: "Retest of the range edge", position: 2 })
      .returning({ id: variantRuleChanges.id }) as [{ id: string }];
    [{ id: tradeId }] = await db
      .insert(trades)
      .values({
        userId, accountId, instrumentId: EURUSD, ...EURUSD_SPECS, setupId, variantId, direction: "long",
        entryPrice: "1.08450", stopPrice: "1.08450", stopPriceInitial: "1.08290", targetPrice: "1.08866", size: "1.20",
        openedAt: new Date("2026-03-10T08:15:00Z"), session: "london", notes: "Clean breakouts after the Asian range",
        externalId: "mt5-1001", source: "mt5",
      })
      .returning({ id: trades.id }) as [{ id: string }];
  });

  it("stores the stop first set beside the moved one", async () => {
    const [row] = await db.select({ stop: trades.stopPrice, initial: trades.stopPriceInitial }).from(trades).where(eq(trades.id, tradeId));
    expect(row).toEqual({ stop: "1.0845000000", initial: "1.0829000000" });
  });

  it("a rule check points at exactly one effective rule: a Base rule or a variant change", async () => {
    await db.insert(tradeRuleChecks).values([
      { userId, tradeId, setupRuleId: ruleId, ruleKind: "entry", ruleText: "Asian range under 30 pips", followed: true },
      { userId, tradeId, variantRuleChangeId: changeId, ruleKind: "entry", ruleText: "Retest of the range edge", followed: false },
    ]);
    const both = db.insert(tradeRuleChecks).values({ userId, tradeId, setupRuleId: ruleId, variantRuleChangeId: changeId, ruleKind: "entry", ruleText: "x", followed: true });
    expect(await pgError(both)).toMatchObject({ constraint: "trade_rule_checks_one_rule_ck" });
    const neither = db.insert(tradeRuleChecks).values({ userId, tradeId, ruleKind: "entry", ruleText: "x", followed: true });
    expect(await pgError(neither)).toMatchObject({ constraint: "trade_rule_checks_one_rule_ck" });
    const twice = db.insert(tradeRuleChecks).values({ userId, tradeId, setupRuleId: ruleId, ruleKind: "entry", ruleText: "x", followed: true });
    expect(await pgError(twice)).toMatchObject({ constraint: "trade_rule_checks_rule_uq" });
  });

  it("a rule with checks on it can't be deleted", async () => {
    expect(await pgError(db.delete(setupRules).where(eq(setupRules.id, ruleId)))).toMatchObject({ code: "23503" });
  });

  it("an account with trades can't be deleted until its trades are (no cascade)", async () => {
    expect(await pgError(db.delete(tradingAccounts).where(eq(tradingAccounts.id, accountId)))).toMatchObject({
      constraint: "trades_account_id_trading_accounts_id_fk",
    });
  });

  it("an added rule needs its kind, text and position", async () => {
    const bare = db.insert(variantRuleChanges).values({ userId, variantId, action: "add", text: "No kind" });
    expect(await pgError(bare)).toMatchObject({ constraint: "variant_rule_changes_shape_ck" });
  });

  it("a setup has one main variant", async () => {
    const second = db.insert(setupVariants).values({ userId, setupId, key: "B", name: "Retest", status: "main" });
    expect(await pgError(second)).toMatchObject({ constraint: "setup_variants_one_main_uq" });
  });

  it("external_id is unique per account when set", async () => {
    const base = { userId, instrumentId: EURUSD, ...EURUSD_SPECS, direction: "short" as const, entryPrice: "1.1", size: "0.5", openedAt: new Date() };
    expect(await pgError(db.insert(trades).values({ ...base, accountId, externalId: "mt5-1001" }))).toMatchObject({ constraint: "trades_external_uq" });
    await db.insert(trades).values([{ ...base, accountId: otherAccountId, externalId: "mt5-1001" }, { ...base, accountId }, { ...base, accountId }]);
  });

  it("finds trades and reviews by full-text search, stemmed", async () => {
    await db.insert(dailyReviews).values({ userId, date: "2026-03-10", wentWrong: "Chased a breakout after news", focus: 3 });
    const tradesFound = await db.select({ id: trades.id }).from(trades).where(sql`${trades.search} @@ plainto_tsquery('english', 'breakout')`);
    expect(tradesFound.map((t) => t.id)).toEqual([tradeId]);
    const reviewsFound = await db.select({ date: dailyReviews.date }).from(dailyReviews).where(sql`${dailyReviews.search} @@ plainto_tsquery('english', 'chasing news')`);
    expect(reviewsFound).toEqual([{ date: "2026-03-10" }]);
  });

  it("a deleted user takes every journal row with them", async () => {
    const res = await fetch(h.url("/api/v1/me"), { headers: { authorization: `Bearer ${token}` } });
    expect(res.status).toBe(200);
    await db.delete(user).where(eq(user.id, userId));
    const left = await db.execute<{ table_name: string; n: number }>(sql`
      select 'trading_accounts' table_name, count(*)::int n from journal.trading_accounts where user_id = ${userId}
      union all select 'trades', count(*)::int from journal.trades where user_id = ${userId}
      union all select 'trade_rule_checks', count(*)::int from journal.trade_rule_checks where user_id = ${userId}
      union all select 'setups', count(*)::int from journal.setups where user_id = ${userId}
      union all select 'setup_rules', count(*)::int from journal.setup_rules where user_id = ${userId}
      union all select 'variant_rule_changes', count(*)::int from journal.variant_rule_changes where user_id = ${userId}
      union all select 'daily_reviews', count(*)::int from journal.daily_reviews where user_id = ${userId}
      union all select 'instruments', count(*)::int from journal.instruments where user_id = ${userId}`);
    expect(left.rows.every((r) => r.n === 0)).toBe(true);
    // The global rows stay.
    expect((await db.select({ id: instruments.id }).from(instruments).where(sql`${instruments.userId} is null`)).length).toBe(20);
  });
});
