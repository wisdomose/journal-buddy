import { createServer, type Server } from "node:http";
import type { AddressInfo } from "node:net";
import type { NestFastifyApplication } from "@nestjs/platform-fastify";
import { Redis } from "ioredis";
import pg from "pg";
import { expect } from "vitest";
import { createApp } from "../src/app.js";
import { Mailer, type OutgoingEmail } from "../src/auth/email/mailer.js";
import { loadEnv, type Env } from "../src/config/env.js";
import { runMigrations } from "../src/db/migrate.js";

/** A test signing certificate digest; the Android origin and assetlinks are derived from it. */
export const TEST_CERT_SHA256 =
  "14:6D:E9:83:C5:73:06:50:D8:EE:B9:95:2F:34:FC:64:16:A0:83:42:E6:1D:BE:A8:8A:04:96:B2:3F:CF:44:E5";

export class RecordingMailer extends Mailer {
  readonly sent: OutgoingEmail[] = [];
  send(email: OutgoingEmail): Promise<void> {
    this.sent.push(email);
    return Promise.resolve();
  }
  /** The newest email to `to`, with the code and link it carries. */
  latestTo(to: string) {
    const email = this.sent.findLast((e) => e.to === to);
    if (!email) throw new Error(`No email sent to ${to}`);
    const code = /Your code: (\d{3}) (\d{3})/.exec(email.text);
    const link = /https:\/\/\S+\/auth\/(?:verify|reset)\?\S+/.exec(email.text);
    if (!code || !link) throw new Error("Email has no code or link");
    return { email, code: `${code[1]}${code[2]}`, link: link[0] };
  }
}

/**
 * Stands in for api.frankfurter.dev, so no test reaches the real service. `/v2/currencies` lists
 * `currencies`; `/v2/rates` answers whatever `rates` returns for the request's query, or fails with
 * `failures[0]` (and drops it) while any are queued. Every request is recorded.
 */
export class FrankfurterStub {
  currencies = ["USD", "EUR", "GBP", "JPY", "CHF", "CAD", "AUD", "NZD", "XAU", "XAG", "BTC", "USDT"];
  rates: (query: URLSearchParams) => unknown[] = () => [];
  failures: number[] = [];
  readonly requests: URL[] = [];
  private server?: Server;

  async start(): Promise<string> {
    this.server = createServer((req, res) => {
      const url = new URL(req.url ?? "/", "http://stub");
      this.requests.push(url);
      const send = (status: number, body: unknown) => {
        res.writeHead(status, { "content-type": "application/json" });
        res.end(JSON.stringify(body));
      };
      if (url.pathname === "/v2/currencies") return send(200, this.currencies.map((iso_code) => ({ iso_code })));
      if (url.pathname === "/v2/rates") {
        const failure = this.failures.shift();
        if (failure) return send(failure, { status: failure, message: "stub failure" });
        return send(200, this.rates(url.searchParams));
      }
      send(404, { status: 404, message: "not found" });
    });
    await new Promise<void>((resolve) => this.server!.listen(0, "127.0.0.1", resolve));
    return `http://127.0.0.1:${(this.server.address() as AddressInfo).port}`;
  }

  async stop(): Promise<void> {
    await new Promise<void>((resolve) => (this.server ? this.server.close(() => resolve()) : resolve()));
  }
}

export interface Harness {
  app: NestFastifyApplication;
  env: Env;
  mailer: RecordingMailer;
  frankfurter: FrankfurterStub;
  redis: Redis;
  url: (path: string) => string;
  close: () => Promise<void>;
}

/**
 * Boots the real app on a free port against Postgres and Redis from TEST_DATABASE_URL and
 * TEST_REDIS_URL (CI service containers, or `docker run` locally), starting from empty stores.
 */
export async function startHarness(options: { frankfurter?: FrankfurterStub } = {}): Promise<Harness> {
  const databaseUrl = process.env.TEST_DATABASE_URL ?? "postgres://postgres:test@127.0.0.1:55432/journal_test";
  const redisUrl = process.env.TEST_REDIS_URL ?? "redis://127.0.0.1:56379";
  // An S3-compatible server standing in for R2 (adobe/s3mock), with the bucket "test".
  const s3Url = process.env.TEST_S3_URL ?? "http://127.0.0.1:59090";

  const admin = new pg.Client({ connectionString: databaseUrl });
  await admin.connect();
  await admin.query('drop schema if exists auth cascade; drop schema if exists journal cascade; drop schema if exists drizzle cascade');
  await admin.end();
  await runMigrations(databaseUrl);

  const redis = new Redis(redisUrl);
  await redis.flushdb();

  const frankfurter = options.frankfurter ?? new FrankfurterStub();
  const frankfurterUrl = await frankfurter.start();

  const env = loadEnv({
    NODE_ENV: "test",
    DATABASE_URL: databaseUrl,
    REDIS_URL: redisUrl,
    BETTER_AUTH_SECRET: "test-secret-test-secret-test-secret-0123",
    BETTER_AUTH_URL: "https://journal.wisdomose.com",
    RESEND_API_KEY: "re_test_unused",
    R2_ACCOUNT_ID: "test",
    R2_ACCESS_KEY_ID: "test",
    R2_SECRET_ACCESS_KEY: "test",
    R2_BUCKET: "test",
    R2_ENDPOINT: s3Url,
    ANDROID_APK_CERT_SHA256: TEST_CERT_SHA256,
    FRANKFURTER_URL: frankfurterUrl,
  });
  const mailer = new RecordingMailer();
  const app = await createApp(env, { logger: false, mailer });
  await app.listen({ port: 0, host: "127.0.0.1" });
  const address = app.getHttpServer().address();
  if (!address || typeof address === "string") throw new Error("No port");
  const base = `http://127.0.0.1:${address.port}`;

  return {
    app,
    env,
    mailer,
    frankfurter,
    redis,
    url: (path) => `${base}${path}`,
    close: async () => {
      await app.close();
      await frankfurter.stop();
      redis.disconnect();
    },
  };
}

let ipCounter = 0;
/** Each test talks from its own address so Better Auth's per-IP rate limits don't cross tests. */
export function freshIp(): string {
  ipCounter += 1;
  return `198.51.100.${ipCounter}`;
}

/**
 * Better Auth refuses a POST with no Origin header (MISSING_OR_NULL_ORIGIN), cookie or not, so a
 * native client sends the site's own origin on every /api/auth call, as the Android app does.
 * Pass `origin: ""` to leave it out.
 */
export const SITE_ORIGIN = "https://journal.wisdomose.com";

export async function postJson(h: Harness, path: string, body: unknown, headers: Record<string, string> = {}) {
  const { origin = path.startsWith("/api/auth/") ? SITE_ORIGIN : "", ...rest } = headers;
  const res = await fetch(h.url(path), {
    method: "POST",
    headers: { "content-type": "application/json", ...(origin ? { origin } : {}), ...rest },
    body: JSON.stringify(body),
  });
  const text = await res.text();
  return { res, body: text ? (JSON.parse(text) as Record<string, any>) : null };
}

export async function getJson(h: Harness, path: string, headers: Record<string, string> = {}) {
  const res = await fetch(h.url(path), { headers });
  const text = await res.text();
  let body: any;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    body = text;
  }
  return { res, body };
}

export const TEST_PASSWORD = "correct horse battery";

/** Signs up, verifies the email by code, and returns the session token (set-auth-token). */
export async function signUpAndSignIn(h: Harness, email: string, ip = freshIp()): Promise<string> {
  const signUp = await postJson(h, "/api/auth/sign-up/email", { email, password: TEST_PASSWORD, name: "Alex" }, { "cf-connecting-ip": ip });
  expect(signUp.res.status).toBe(200);
  const { code } = h.mailer.latestTo(email);
  const verify = await postJson(h, "/api/auth/email-otp/verify-email", { email, otp: code }, { "cf-connecting-ip": ip });
  expect(verify.res.status).toBe(200);
  const token = verify.res.headers.get("set-auth-token");
  expect(token).toBeTruthy();
  return token!;
}

/** A JSON call to the API as one user: the parsed body (problem+json too) and the response. */
export function client(h: Harness, token: string) {
  const call = async (method: string, path: string, body?: unknown, headers: Record<string, string> = {}) => {
    const res = await fetch(h.url(`/api/v1${path}`), {
      method,
      headers: {
        authorization: `Bearer ${token}`,
        ...(body === undefined ? {} : { "content-type": "application/json" }),
        ...headers,
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const text = await res.text();
    let json: any;
    try {
      json = text ? JSON.parse(text) : null;
    } catch {
      json = text;
    }
    return { status: res.status, body: json, headers: res.headers };
  };
  return {
    get: (path: string, headers?: Record<string, string>) => call("GET", path, undefined, headers),
    post: (path: string, body?: unknown, headers?: Record<string, string>) => call("POST", path, body ?? {}, headers),
    put: (path: string, body: unknown, headers?: Record<string, string>) => call("PUT", path, body, headers),
    patch: (path: string, body: unknown, headers?: Record<string, string>) => call("PATCH", path, body, headers),
    del: (path: string, headers?: Record<string, string>, body?: unknown) => call("DELETE", path, body, headers),
  };
}
export type Client = ReturnType<typeof client>;
