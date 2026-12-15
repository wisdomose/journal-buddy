import { getQueueToken } from "@nestjs/bullmq";
import { type Queue, QueueEvents } from "bullmq";
import { readFileSync } from "node:fs";
import { and, count, eq, sql } from "drizzle-orm";
import { Temporal } from "temporal-polyfill";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { chooseRate, type FxRow } from "../src/calc/index.js";
import { DATABASE, type Database } from "../src/db/client.js";
import { fxRates } from "../src/db/schema/index.js";
import { FX_JOB, FX_JOB_OPTIONS, FX_QUEUE, FX_SCHEDULE } from "../src/fx/fx-rates.jobs.js";
import { BACKFILL_DAYS, FxRatesService } from "../src/fx/fx-rates.service.js";
import { FrankfurterStub, getJson, signUpAndSignIn, startHarness, type Harness } from "./harness.js";

/**
 * The FX job end to end: the real app, its BullMQ worker and Postgres, with Frankfurter stubbed.
 * The stub answers every requested quote for every day in the range; `bump` shifts the rates so a
 * re-fetch can be told apart.
 */
const stub = new FrankfurterStub();
let bump = 0;
stub.rates = (q) => {
  const quotes = q.get("quotes")!.split(",");
  const rows: unknown[] = [];
  for (let d = Temporal.PlainDate.from(q.get("from")!); Temporal.PlainDate.compare(d, Temporal.PlainDate.from(q.get("to")!)) <= 0; d = d.add({ days: 1 })) {
    for (const [i, quote] of quotes.entries()) {
      rows.push({ date: d.toString(), base: q.get("base"), quote, rate: Number((1.1 + i / 10 + bump).toFixed(4)) });
    }
  }
  return rows;
};

let h: Harness;
let db: Database;
let queue: Queue;
let events: QueueEvents;
const today = Temporal.Now.plainDateISO("UTC");

async function rowCount() {
  const [row] = await db.select({ n: count() }).from(fxRates);
  return row!.n;
}

async function runJob(opts = FX_JOB_OPTIONS) {
  const job = await queue.add(FX_JOB, {}, opts);
  await job.waitUntilFinished(events, 15_000);
  return (await queue.getJob(job.id!))!;
}

beforeAll(async () => {
  h = await startHarness({ frankfurter: stub });
  db = h.app.get<Database>(DATABASE);
  queue = h.app.get<Queue>(getQueueToken(FX_QUEUE));
  events = new QueueEvents(FX_QUEUE, { connection: { url: h.env.REDIS_URL }, prefix: "jb" });
  await events.waitUntilReady();
});
afterAll(async () => {
  await events?.close();
  await h?.close();
});

describe("FX rates job", () => {
  it("backfills the last 30 days on first start", async () => {
    // Queued by the app at boot because the table was empty.
    for (let i = 0; i < 100 && (await rowCount()) === 0; i++) await new Promise((r) => setTimeout(r, 100));

    const request = stub.requests.find((u) => u.pathname === "/v2/rates")!;
    expect(request.searchParams.get("base")).toBe("EUR");
    expect(request.searchParams.get("from")).toBe(today.subtract({ days: BACKFILL_DAYS }).toString());
    expect(request.searchParams.get("to")).toBe(today.toString());
    // Account currencies plus the seeded instruments' quote currencies (USDT counts as USD); EUR is the base.
    expect(request.searchParams.get("quotes")).toBe("AUD,CAD,CHF,GBP,JPY,NZD,USD");

    const days = BACKFILL_DAYS + 1;
    expect(await rowCount()).toBe(days * 7);
    const [usd] = await db
      .select({ rate: fxRates.rate })
      .from(fxRates)
      .where(and(eq(fxRates.base, "EUR"), eq(fxRates.quote, "USD"), eq(fxRates.date, today.toString())));
    expect(Number(usd!.rate)).toBe(1.7);
  });

  it("registers the daily run at 22:30 UTC", async () => {
    const schedulers = await queue.getJobSchedulers();
    expect(schedulers).toEqual([expect.objectContaining({ key: FX_SCHEDULE.id, pattern: "30 22 * * *", tz: "UTC", name: FX_JOB })]);
  });

  it("is idempotent, and refreshes the last few days on the next run", async () => {
    const before = await rowCount();
    bump = 0.01;
    stub.requests.length = 0;
    const job = await runJob();
    expect(job.returnvalue).toMatchObject({
      to: today.toString(),
      rows: 4 * 7,
      fetches: [{ from: today.subtract({ days: 3 }).toString(), to: today.toString(), quotes: ["AUD", "CAD", "CHF", "GBP", "JPY", "NZD", "USD"], rows: 4 * 7 }],
    });
    expect(await rowCount()).toBe(before);

    const rate = async (date: Temporal.PlainDate) =>
      (
        await db
          .select({ rate: fxRates.rate })
          .from(fxRates)
          .where(and(eq(fxRates.quote, "USD"), eq(fxRates.date, date.toString())))
      )[0]!.rate;
    expect(Number(await rate(today))).toBe(1.71);
    expect(Number(await rate(today.subtract({ days: 10 })))).toBe(1.7);
  });

  it("retries a failed fetch with backoff", async () => {
    stub.failures = [503, 503];
    const job = await runJob({ ...FX_JOB_OPTIONS, backoff: { type: "fixed", delay: 50 } });
    expect(job.attemptsMade).toBe(3);
    expect(await job.isCompleted()).toBe(true);
    expect(FX_JOB_OPTIONS).toMatchObject({ attempts: 5, backoff: { type: "exponential" } });
  });

  it("backfills 30 days for a currency that becomes needed later, and only refreshes the rest", async () => {
    // XAG is new: no instrument quoted in it until now, so it has no history at all.
    await db.execute(
      sql`insert into journal.instruments (symbol, asset_class, base_ccy, quote_ccy, pip_size, contract_size, size_step, price_precision, id)
          values ('XAGXAG', 'metal', 'XAU', 'XAG', 0.01, 1, 0.01, 2, '01a27a85-ffff-7000-8000-000000000002')`,
    );
    stub.requests.length = 0;
    const job = await runJob();
    const rates = stub.requests.filter((u) => u.pathname === "/v2/rates").map((u) => Object.fromEntries(u.searchParams));
    expect(rates).toEqual([
      { base: "EUR", quotes: "XAG", from: today.subtract({ days: BACKFILL_DAYS }).toString(), to: today.toString() },
      { base: "EUR", quotes: "AUD,CAD,CHF,GBP,JPY,NZD,USD", from: today.subtract({ days: 3 }).toString(), to: today.toString() },
    ]);
    expect(job.returnvalue.rows).toBe(BACKFILL_DAYS + 1 + 4 * 7);
    const [xag] = await db.select({ n: count() }).from(fxRates).where(eq(fxRates.quote, "XAG"));
    expect(xag!.n).toBe(BACKFILL_DAYS + 1);

    // Next run: XAG has its history now, so it is only refreshed like the rest.
    stub.requests.length = 0;
    await runJob();
    expect(stub.requests.filter((u) => u.pathname === "/v2/rates").map((u) => u.searchParams.get("quotes"))).toEqual(["AUD,CAD,CHF,GBP,JPY,NZD,USD,XAG"]);
    await db.execute(sql`delete from journal.instruments where symbol = 'XAGXAG'`);
  });

  it("ensureRates fetches only the older days a currency is missing, for imports of old trades", async () => {
    const service = h.app.get(FxRatesService);
    const from = today.subtract({ days: 60 });
    const firstStored = today.subtract({ days: BACKFILL_DAYS });
    stub.requests.length = 0;
    // USDT counts as USD; EUR is the base and never fetched; ZZZ is unknown to Frankfurter; BTC has no rows at all.
    const result = await service.ensureRates(["USDT", "GBP", "EUR", "ZZZ", "BTC"], from.toString());
    const rates = stub.requests.filter((u) => u.pathname === "/v2/rates").map((u) => Object.fromEntries(u.searchParams));
    expect(rates).toEqual([
      { base: "EUR", quotes: "BTC", from: from.toString(), to: today.toString() },
      { base: "EUR", quotes: "GBP,USD", from: from.toString(), to: firstStored.subtract({ days: 1 }).toString() },
    ]);
    expect(result.rows).toBe(61 + 2 * 30);
    const [gbp] = await db.select({ n: count() }).from(fxRates).where(eq(fxRates.quote, "GBP"));
    expect(gbp!.n).toBe(61);

    // Everything from that date is stored now: nothing more to fetch.
    stub.requests.length = 0;
    expect(await service.ensureRates(["USD", "GBP", "BTC"], from.toString())).toMatchObject({ fetches: [], rows: 0 });
    expect(stub.requests.filter((u) => u.pathname === "/v2/rates")).toEqual([]);
  });

  it("ensureRates splits a long range into requests of at most a year", async () => {
    const service = h.app.get(FxRatesService);
    const from = today.subtract({ days: 60 + 500 });
    stub.requests.length = 0;
    await service.ensureRates(["CHF"], from.toString());
    const ranges = stub.requests.filter((u) => u.pathname === "/v2/rates").map((u) => [u.searchParams.get("from"), u.searchParams.get("to")]);
    expect(ranges).toEqual([
      [from.toString(), from.add({ days: 365 }).toString()],
      [from.add({ days: 366 }).toString(), today.subtract({ days: 31 }).toString()],
    ]);
  });

  it("leaves out currencies Frankfurter doesn't know", async () => {
    await db.execute(
      sql`insert into journal.instruments (symbol, asset_class, base_ccy, quote_ccy, pip_size, contract_size, size_step, price_precision, id)
          values ('ODDPAIR', 'fx', 'USD', 'ZZZ', 0.0001, 100000, 0.01, 5, '01a27a85-ffff-7000-8000-000000000001')`,
    );
    stub.requests.length = 0;
    await runJob();
    expect(stub.requests.find((u) => u.pathname === "/v2/rates")!.searchParams.get("quotes")).toBe("AUD,CAD,CHF,GBP,JPY,NZD,USD");
    await db.execute(sql`delete from journal.instruments where symbol = 'ODDPAIR'`);
  });
});

describe("GET /api/v1/fx-rates", () => {
  let token: string;
  beforeAll(async () => {
    token = await signUpAndSignIn(h, "rates@example.com");
    // Only the rows each test writes; the job tests above stored months of stub rates.
    await db.delete(fxRates);
  });

  it("needs a session", async () => {
    const { res } = await getJson(h, "/api/v1/fx-rates");
    expect(res.status).toBe(401);
  });

  it("gives every stored row from the 7 days ending on `to`, oldest first", async () => {
    await db.insert(fxRates).values([
      { date: "2026-02-24", base: "EUR", quote: "GBP", rate: "0.8300" },
      { date: "2026-02-25", base: "EUR", quote: "GBP", rate: "0.8350" },
      { date: "2026-03-02", base: "EUR", quote: "GBP", rate: "0.8400" },
      { date: "2026-03-03", base: "EUR", quote: "GBP", rate: "0.8450" },
      { date: "2026-03-05", base: "EUR", quote: "GBP", rate: "0.8500" },
      { date: "2026-03-03", base: "EUR", quote: "JPY", rate: "163.00" },
    ]);
    const { res, body } = await getJson(h, "/api/v1/fx-rates?to=2026-03-03", { authorization: `Bearer ${token}` });
    expect(res.status).toBe(200);
    expect(body).toEqual({
      from: "2026-02-25",
      to: "2026-03-03",
      rates: [
        { date: "2026-02-25", base: "EUR", quote: "GBP", rate: "0.835" },
        { date: "2026-03-02", base: "EUR", quote: "GBP", rate: "0.84" },
        { date: "2026-03-03", base: "EUR", quote: "GBP", rate: "0.845" },
        { date: "2026-03-03", base: "EUR", quote: "JPY", rate: "163" },
      ],
    });
  });

  it("takes an explicit range up to 31 days", async () => {
    const auth = { authorization: `Bearer ${token}` };
    const { res, body } = await getJson(h, "/api/v1/fx-rates?from=2026-03-04&to=2026-03-05", auth);
    expect(res.status).toBe(200);
    expect(body).toEqual({ from: "2026-03-04", to: "2026-03-05", rates: [{ date: "2026-03-05", base: "EUR", quote: "GBP", rate: "0.85" }] });
    expect((await getJson(h, "/api/v1/fx-rates?from=2026-02-01&to=2026-03-03", auth)).res.status).toBe(200);
    const tooLong = await getJson(h, "/api/v1/fx-rates?from=2026-01-31&to=2026-03-03", auth);
    expect(tooLong.res.status).toBe(400);
    expect(tooLong.body.code).toBe("bad_request");
    expect((await getJson(h, "/api/v1/fx-rates?from=2026-03-05&to=2026-03-04", auth)).res.status).toBe(400);
  });

  it("refuses a date that isn't YYYY-MM-DD", async () => {
    const { res, body } = await getJson(h, "/api/v1/fx-rates?to=04-03-2026", { authorization: `Bearer ${token}` });
    expect(res.status).toBe(400);
    expect(body.code).toBe("bad_request");
  });
});

/**
 * The app picks a trade's rate offline from GET /fx-rates with the calculation module's own rate
 * selection (its copy of calc/fx.ts). For every case in spec/calc-cases/fx-rates.json, that choice
 * over the endpoint's rows must equal both the case and the server's own choice from everything stored.
 */
describe("GET /api/v1/fx-rates gives the app what it needs to choose the server's rate", () => {
  const file = JSON.parse(readFileSync(new URL("../../../spec/calc-cases/fx-rates.json", import.meta.url), "utf8")) as {
    cases: { name: string; input: { from: string; to: string; on: string; rates: FxRow[] }; expected: { rate: string | null; date: string | null } }[];
  };
  let token: string;
  beforeAll(async () => {
    token = await signUpAndSignIn(h, "rates-cases@example.com");
  });

  for (const c of file.cases) {
    it(c.name, async () => {
      await db.delete(fxRates);
      if (c.input.rates.length) await db.insert(fxRates).values(c.input.rates.map((r) => ({ ...r, rate: String(r.rate) })));

      const { res, body } = await getJson(h, `/api/v1/fx-rates?to=${c.input.on}`, { authorization: `Bearer ${token}` });
      expect(res.status).toBe(200);
      const app = chooseRate(body.rates as FxRow[], c.input.from, c.input.to, c.input.on);
      const server = await h.app.get(FxRatesService).chooseStoredRate(c.input.from, c.input.to, c.input.on);

      expect({ rate: app?.rate.toString() ?? null, date: app?.date ?? null }).toEqual({ rate: server?.rate.toString() ?? null, date: server?.date ?? null });
      if (c.expected.rate === null) expect(server).toBeNull();
      else expect(server!.rate.eq(c.expected.rate)).toBe(true);
      expect(server?.date ?? null).toBe(c.expected.date);
    });
  }
});
