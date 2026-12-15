import { ListObjectsV2Command, S3Client } from "@aws-sdk/client-s3";
import { getQueueToken } from "@nestjs/bullmq";
import { crc32, deflateSync } from "node:zlib";
import type { Queue } from "bullmq";
import { eq, sql } from "drizzle-orm";
import { v7 as uuidv7 } from "uuid";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { DATABASE, type Database } from "../src/db/client.js";
import * as schema from "../src/db/schema/index.js";
import { ACCOUNT_DELETION_QUEUE, AccountDeletionService } from "../src/me/account-deletion.js";
import { ScreenshotsService, USER_SCREENSHOT_QUOTA_BYTES } from "../src/screenshots/screenshots.service.js";
import { ObjectStorage } from "../src/storage/object-storage.js";
import { type Client, client, freshIp, postJson, signUpAndSignIn, startHarness, TEST_PASSWORD, type Harness } from "./harness.js";

/** Screenshots through a local S3 server standing in for R2, the pending cleanup, and DELETE /me. */
let h: Harness;
let db: Database;
let storage: ObjectStorage;
let s3: S3Client;

/** A real PNG of the given size (grey pixels), so the dimensions come from its header. */
function png(width: number, height: number): Buffer {
  const chunk = (type: string, data: Buffer) => {
    const body = Buffer.concat([Buffer.from(type, "ascii"), data]);
    const out = Buffer.alloc(8 + data.length + 4);
    out.writeUInt32BE(data.length, 0);
    body.copy(out, 4);
    out.writeUInt32BE(crc32(body), 8 + data.length);
    return out;
  };
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header[8] = 8; // bit depth
  header[9] = 0; // greyscale
  const raw = Buffer.alloc((width + 1) * height, 0x80);
  for (let y = 0; y < height; y++) raw[y * (width + 1)] = 0;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk("IHDR", header), chunk("IDAT", deflateSync(raw)), chunk("IEND", Buffer.alloc(0))]);
}

async function keysUnder(prefix: string): Promise<string[]> {
  const page = await s3.send(new ListObjectsV2Command({ Bucket: h.env.R2_BUCKET, Prefix: prefix }));
  return (page.Contents ?? []).map((o) => o.Key!);
}

async function newTrade(c: Client): Promise<string> {
  const instrumentId = ((await c.get("/instruments")).body as any[]).find((i) => i.symbol === "EURUSD").id;
  const account = (await c.post("/accounts", { name: "Main", accountCurrency: "USD", startingBalance: "10000" })).body.id;
  const id = uuidv7();
  const res = await c.put(`/trades/${id}`, {
    accountId: account,
    instrumentId,
    direction: "long",
    entryPrice: "1.0845",
    stopPrice: "1.0829",
    size: "1",
    riskMode: "pct",
    riskValue: "1",
    openedAt: "2026-12-10T09:00:00.000Z",
    exits: [],
    notes: "Screenshot trade",
    clientUpdatedAt: new Date().toISOString(),
  });
  expect(res.status).toBe(201);
  return id;
}

async function upload(c: Client, tradeId: string, file: Buffer, declared = file.length, label = "M15") {
  const id = uuidv7();
  const url = await c.post(`/trades/${tradeId}/screenshots/upload-url`, { id, contentType: "image/png", bytes: declared, timeframeLabel: label });
  expect(url.status).toBe(200);
  const put = await fetch(url.body.uploadUrl, { method: "PUT", headers: { "content-type": "image/png" }, body: new Uint8Array(file) });
  expect(put.status).toBe(200);
  return { id, url: url.body };
}

beforeAll(async () => {
  h = await startHarness();
  db = h.app.get<Database>(DATABASE);
  storage = h.app.get(ObjectStorage);
  s3 = new S3Client({ region: "auto", endpoint: h.env.R2_ENDPOINT, forcePathStyle: true, credentials: { accessKeyId: "test", secretAccessKey: "test" } });
});
afterAll(async () => {
  s3?.destroy();
  await h?.close();
});

describe("screenshots", () => {
  let a: Client;
  let b: Client;
  let tradeId: string;

  beforeAll(async () => {
    a = client(h, await signUpAndSignIn(h, "shots@example.com"));
    b = client(h, await signUpAndSignIn(h, "peeker@example.com"));
    tradeId = await newTrade(a);
  });

  it("presigns, uploads, confirms with the image's dimensions, and reads back through a presigned GET", async () => {
    const file = png(32, 18);
    const { id, url } = await upload(a, tradeId, file);
    expect(url.screenshot).toMatchObject({ id, status: "pending", url: null, position: 0 });
    expect(url.uploadUrl).toContain("X-Amz-Expires=600");
    expect(url.uploadUrl).toMatch(/X-Amz-SignedHeaders=[^&]*content-length/);
    expect(url.uploadUrl).toMatch(/X-Amz-SignedHeaders=[^&]*content-type/);

    const confirmed = await a.post(`/trades/${tradeId}/screenshots/${id}/confirm`);
    expect(confirmed.status).toBe(200);
    expect(confirmed.body).toMatchObject({ status: "ready", width: 32, height: 18, bytes: file.length, timeframeLabel: "M15" });
    expect((await a.post(`/trades/${tradeId}/screenshots/${id}/confirm`)).body.status).toBe("ready");
    expect((await a.post(`/trades/${tradeId}/screenshots/upload-url`, { id, contentType: "image/png", bytes: 10 })).body.code).toBe("screenshot_ready");

    const trade = (await a.get(`/trades/${tradeId}`)).body;
    expect(trade.screenshots).toHaveLength(1);
    const read = await fetch(trade.screenshots[0].url);
    expect(read.status).toBe(200);
    expect(Buffer.from(await read.arrayBuffer()).equals(file)).toBe(true);
  });

  it("reorders and relabels, and deletes the object with the screenshot", async () => {
    const second = await upload(a, tradeId, png(10, 10), undefined, "H4");
    await a.post(`/trades/${tradeId}/screenshots/${second.id}/confirm`);
    const moved = await a.patch(`/trades/${tradeId}/screenshots/${second.id}`, { position: 0, timeframeLabel: "H1" });
    expect(moved.body).toMatchObject({ position: 0, timeframeLabel: "H1" });
    let shots = (await a.get(`/trades/${tradeId}`)).body.screenshots;
    expect(shots.map((s: any) => [s.timeframeLabel, s.position])).toEqual([["H1", 0], ["M15", 1]]);
    expect((await a.patch(`/trades/${tradeId}/screenshots/${second.id}`, { timeframeLabel: "D1" }, { "if-match": "1" })).status).toBe(409);

    const [row] = await db.select().from(schema.tradeScreenshots).where(eq(schema.tradeScreenshots.id, second.id));
    expect(await storage.head(row!.objectKey)).not.toBeNull();
    expect((await b.del(`/trades/${tradeId}/screenshots/${second.id}`)).status).toBe(404);
    expect((await a.del(`/trades/${tradeId}/screenshots/${second.id}`)).status).toBe(204);
    expect(await storage.head(row!.objectKey)).toBeNull();
    shots = (await a.get(`/trades/${tradeId}`)).body.screenshots;
    expect(shots.map((s: any) => [s.timeframeLabel, s.position])).toEqual([["M15", 0]]);
  });

  it("refuses uploads that don't match: missing, a different size, not an image, over 10 MB, someone else's trade", async () => {
    const missing = uuidv7();
    await a.post(`/trades/${tradeId}/screenshots/upload-url`, { id: missing, contentType: "image/png", bytes: 100 });
    expect((await a.post(`/trades/${tradeId}/screenshots/${missing}/confirm`)).body.code).toBe("upload_missing");

    const file = png(8, 8);
    const wrongSize = await upload(a, tradeId, file, file.length + 5);
    expect((await a.post(`/trades/${tradeId}/screenshots/${wrongSize.id}/confirm`)).body.code).toBe("upload_size_mismatch");

    const text = Buffer.from("not an image at all, just text");
    const notImage = await upload(a, tradeId, text);
    expect((await a.post(`/trades/${tradeId}/screenshots/${notImage.id}/confirm`)).body.code).toBe("not_an_image");

    expect((await a.post(`/trades/${tradeId}/screenshots/upload-url`, { id: uuidv7(), contentType: "image/png", bytes: 10 * 1024 * 1024 + 1 })).status).toBe(400);
    expect((await a.post(`/trades/${tradeId}/screenshots/upload-url`, { id: uuidv7(), contentType: "image/gif", bytes: 10 })).status).toBe(400);
    expect((await b.post(`/trades/${tradeId}/screenshots/upload-url`, { id: uuidv7(), contentType: "image/png", bytes: 10 })).status).toBe(404);
  });

  it("removes uploads still pending after 24 hours, objects included", async () => {
    const stale = await upload(a, tradeId, png(4, 4));
    const [row] = await db.select().from(schema.tradeScreenshots).where(eq(schema.tradeScreenshots.id, stale.id));
    await db
      .update(schema.tradeScreenshots)
      .set({ createdAt: sql`now() - interval '25 hours'` })
      .where(eq(schema.tradeScreenshots.id, stale.id));
    const removed = await h.app.get(ScreenshotsService).removeStalePending();
    expect(removed).toBeGreaterThanOrEqual(1);
    expect(await db.select().from(schema.tradeScreenshots).where(eq(schema.tradeScreenshots.id, stale.id))).toEqual([]);
    expect(await storage.head(row!.objectKey)).toBeNull();
    // The confirmed one stays.
    expect((await a.get(`/trades/${tradeId}`)).body.screenshots.map((s: any) => s.status)).toContain("ready");
  });
});

describe("screenshot limits", () => {
  let a: Client;
  let tradeId: string;

  beforeAll(async () => {
    a = client(h, await signUpAndSignIn(h, "limits@example.com"));
    tradeId = await newTrade(a);
  });

  const ask = (id: string, bytes = 100, contentType = "image/png") => a.post(`/trades/${tradeId}/screenshots/upload-url`, { id, contentType, bytes });

  it("makes one row when the same new id is asked for at once, at the next position", async () => {
    const id = uuidv7();
    const answers = await Promise.all([ask(id), ask(id), ask(id)]);
    expect(answers.map((r) => r.status)).toEqual([200, 200, 200]);
    const rows = await db.select().from(schema.tradeScreenshots).where(eq(schema.tradeScreenshots.id, id));
    expect(rows).toHaveLength(1);
    const positions = await Promise.all([ask(uuidv7()), ask(uuidv7()), ask(uuidv7())]);
    expect(positions.map((r) => r.body.screenshot.position).sort()).toEqual([1, 2, 3]);
  });

  it("removes a file sent under the old type when the type changes", async () => {
    const id = uuidv7();
    const first = await ask(id, png(4, 4).length);
    await fetch(first.body.uploadUrl, { method: "PUT", headers: { "content-type": "image/png" }, body: new Uint8Array(png(4, 4)) });
    const [before] = await db.select().from(schema.tradeScreenshots).where(eq(schema.tradeScreenshots.id, id));
    expect(await storage.head(before!.objectKey)).not.toBeNull();
    const again = await ask(id, 200, "image/jpeg");
    expect(again.status).toBe(200);
    const [after] = await db.select().from(schema.tradeScreenshots).where(eq(schema.tradeScreenshots.id, id));
    expect(after!.objectKey).toMatch(/\.jpg$/);
    expect(await storage.head(before!.objectKey)).toBeNull();
  });

  it("allows 20 per trade, then 409 too_many_screenshots", async () => {
    const have = (await db.select().from(schema.tradeScreenshots).where(eq(schema.tradeScreenshots.tradeId, tradeId))).length;
    for (let i = have; i < 20; i++) expect((await ask(uuidv7())).status).toBe(200);
    const over = await ask(uuidv7());
    expect(over.status).toBe(409);
    expect(over.body.code).toBe("too_many_screenshots");
  });

  it("refuses an upload past the user's 2 GB with 413 storage_quota_exceeded", async () => {
    const other = await newTrade(a);
    const service = h.app.get(ScreenshotsService);
    expect(service.quotaBytes).toBe(USER_SCREENSHOT_QUOTA_BYTES);
    const used = (await db.select({ bytes: schema.tradeScreenshots.bytes }).from(schema.tradeScreenshots).where(eq(schema.tradeScreenshots.userId, (await a.get("/me")).body.id))).reduce(
      (n, r) => n + r.bytes,
      0,
    );
    // The same rule at a quota 1,000 bytes above what is stored, rather than 2 GB of uploads.
    service.quotaBytes = used + 1000;
    const res = await a.post(`/trades/${other}/screenshots/upload-url`, { id: uuidv7(), contentType: "image/png", bytes: 2000 });
    expect(res.status).toBe(413);
    expect(res.body.code).toBe("storage_quota_exceeded");
    expect((await a.post(`/trades/${other}/screenshots/upload-url`, { id: uuidv7(), contentType: "image/png", bytes: 500 })).status).toBe(200);
    service.quotaBytes = USER_SCREENSHOT_QUOTA_BYTES;
  });
});

describe("DELETE /me", () => {
  it("refuses a wrong password, and takes a fresh session without one", async () => {
    const token = await signUpAndSignIn(h, "careful@example.com");
    const res = await client(h, token).del("/me", undefined, { password: "not the password" });
    expect(res.status).toBe(403);
    expect(res.body.code).toBe("wrong_password");
    expect((await client(h, token).del("/me")).status).toBe(202);
  });

  it("removes every row, every stored object and the user; other users are untouched", async () => {
    const token = await signUpAndSignIn(h, "leaving@example.com");
    const c = client(h, token);
    const other = client(h, await signUpAndSignIn(h, "staying@example.com"));
    const otherTrade = await newTrade(other);
    const tradeId = await newTrade(c);
    const shot = await upload(c, tradeId, png(6, 6));
    await c.post(`/trades/${tradeId}/screenshots/${shot.id}/confirm`);
    await c.post("/setups", { name: "Gone", riskMode: "pct", riskValue: "1", rules: [{ kind: "entry", text: "x" }] });
    await c.post("/tags", { kind: "mood", name: "Calm" });
    await c.post("/folders", { name: "All", filter: {} });
    await c.put("/reviews/2026-12-10", { wentWell: "fine", clientUpdatedAt: new Date().toISOString() });
    await c.get("/settings");
    await c.patch(`/instruments/${((await c.get("/instruments")).body as any[])[0].id}`, { pipSize: "0.001" });
    const userId = (await c.get("/me")).body.id;
    expect(await keysUnder(`users/${userId}/`)).toHaveLength(1);

    const res = await c.del("/me", undefined, { password: TEST_PASSWORD });
    expect(res.status).toBe(202);
    expect(res.body).toEqual({ status: "deleting" });
    expect((await c.get("/me")).status).toBe(401);

    const queue = h.app.get<Queue>(getQueueToken(ACCOUNT_DELETION_QUEUE));
    for (let i = 0; i < 100; i++) {
      const [left] = await db.select({ id: schema.user.id }).from(schema.user).where(eq(schema.user.id, userId));
      if (!left && (await queue.getJobCounts("active", "waiting")).active === 0) break;
      await new Promise((r) => setTimeout(r, 100));
    }
    expect(await db.select().from(schema.user).where(eq(schema.user.id, userId))).toEqual([]);
    for (const table of [
      schema.trades,
      schema.tradingAccounts,
      schema.setups,
      schema.setupRules,
      schema.setupVariants,
      schema.tags,
      schema.folders,
      schema.dailyReviews,
      schema.tradeScreenshots,
      schema.tradeEvents,
      schema.instruments,
      schema.session,
      schema.account,
    ]) {
      expect(await db.select().from(table).where(eq(table.userId, userId))).toEqual([]);
    }
    expect(await db.select().from(schema.userSettings).where(eq(schema.userSettings.userId, userId))).toEqual([]);
    expect(await keysUnder(`users/${userId}/`)).toEqual([]);
    expect((await other.get(`/trades/${otherTrade}`)).status).toBe(200);
  });
});

describe("DELETE /me when the deletion keeps failing", () => {
  const queue = () => h.app.get<Queue>(getQueueToken(ACCOUNT_DELETION_QUEUE));
  async function waitFor(check: () => Promise<boolean>) {
    for (let i = 0; i < 150; i++) {
      if (await check()) return;
      await new Promise((r) => setTimeout(r, 100));
    }
    throw new Error("timed out");
  }
  const gone = async (userId: string) => (await db.select({ id: schema.user.id }).from(schema.user).where(eq(schema.user.id, userId))).length === 0;

  it("refuses sign-in and uploads while pending, and runs again after every try failed", async () => {
    const deletion = h.app.get(AccountDeletionService);
    const original = deletion.deleteEverything.bind(deletion);
    const saved = deletion.retry;
    deletion.retry = { attempts: 2, backoff: { type: "fixed", delay: 10 } };
    let failing = true;
    deletion.deleteEverything = async (userId: string) => {
      if (failing) throw new Error("R2 is down");
      return original(userId);
    };
    try {
      const email = "stuck@example.com";
      const token = await signUpAndSignIn(h, email);
      const c = client(h, token);
      const tradeId = await newTrade(c);
      const userId = (await c.get("/me")).body.id;
      expect((await c.del("/me")).status).toBe(202);
      const job = () => queue().getJob(`delete-${userId}`);
      await waitFor(async () => (await (await job())?.getState()) === "failed");
      expect(await gone(userId)).toBe(false);

      // While it waits: no new session, and no upload from a session that was already being used.
      const signIn = await postJson(h, "/api/auth/sign-in/email", { email, password: TEST_PASSWORD }, { "cf-connecting-ip": freshIp() });
      expect(signIn.res.status).toBe(403);
      expect(signIn.body?.code).toBe("ACCOUNT_DELETING");
      await expect(h.app.get(ScreenshotsService).uploadUrl(userId, tradeId, { id: uuidv7(), contentType: "image/png", bytes: 10 })).rejects.toMatchObject({
        response: { code: "account_deleting" },
      });

      // Asking again (or the daily sweep) replaces the failed job, which BullMQ would otherwise ignore.
      failing = false;
      await deletion.enqueue(queue(), userId);
      await waitFor(() => gone(userId));
      expect(await db.select().from(schema.trades).where(eq(schema.trades.id, tradeId))).toEqual([]);
      expect(await db.select().from(schema.accountDeletions).where(eq(schema.accountDeletions.userId, userId))).toEqual([]);
    } finally {
      deletion.deleteEverything = original;
      deletion.retry = saved;
    }
  });

  it("the daily sweep queues every unfinished deletion again", async () => {
    const deletion = h.app.get(AccountDeletionService);
    const c = client(h, await signUpAndSignIn(h, "swept@example.com"));
    const userId = (await c.get("/me")).body.id;
    // A deletion asked for whose job was lost (Redis flushed, say).
    await db.insert(schema.accountDeletions).values({ userId });
    expect(await deletion.retryPending(queue())).toBeGreaterThanOrEqual(1);
    await waitFor(() => gone(userId));
  });
});
