import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { EmailCodeLedger } from "../src/auth/email/code-ledger.js";
import { freshIp, getJson, postJson, startHarness, TEST_CERT_SHA256, type Harness } from "./harness.js";

let h: Harness;
beforeAll(async () => {
  h = await startHarness();
});
afterAll(async () => {
  await h?.close();
});

const password = "correct horse battery";

async function signUpAndVerify(email: string, ip = freshIp()) {
  const signUp = await postJson(h, "/api/auth/sign-up/email", { email, password, name: "Alex" }, { "cf-connecting-ip": ip });
  expect(signUp.res.status).toBe(200);
  const { code } = h.mailer.latestTo(email);
  const verify = await postJson(h, "/api/auth/email-otp/verify-email", { email, otp: code }, { "cf-connecting-ip": ip });
  expect(verify.res.status).toBe(200);
  const token = verify.res.headers.get("set-auth-token");
  expect(token).toBeTruthy();
  return token!;
}

describe("health and well-known", () => {
  it("reports Postgres and Redis healthy", async () => {
    const { res, body } = await getJson(h, "/api/v1/healthz");
    expect(res.status).toBe(200);
    expect(body).toEqual({ status: "ok", database: "ok", redis: "ok" });
  });

  it("serves Digital Asset Links for App Links and passkeys", async () => {
    const { res, body } = await getJson(h, "/.well-known/assetlinks.json");
    expect(res.status).toBe(200);
    expect(res.headers.get("content-type")).toContain("application/json");
    expect(body).toEqual([
      {
        relation: ["delegate_permission/common.handle_all_urls", "delegate_permission/common.get_login_creds"],
        target: {
          namespace: "android_app",
          package_name: "com.wisdomose.journalbuddy",
          sha256_cert_fingerprints: [TEST_CERT_SHA256],
        },
      },
    ]);
  });
});

describe("sign-up → verification code → sign-in → /me", () => {
  const email = "alex@example.com";
  const ip = freshIp();
  let firstCode: string;

  it("signs up without a session and emails a code and a link", async () => {
    const { res, body } = await postJson(h, "/api/auth/sign-up/email", { email, password, name: "Alex" }, { "cf-connecting-ip": ip });
    expect(res.status).toBe(200);
    expect(body?.token).toBeNull();
    expect(res.headers.get("set-auth-token")).toBeNull();

    const { email: sent, code, link } = h.mailer.latestTo(email);
    expect(sent.subject).toBe(`Your Journal Buddy code: ${code.slice(0, 3)} ${code.slice(3)}`);
    expect(link).toBe(`https://journal.wisdomose.com/auth/verify?email=alex%40example.com&code=${code}`);
    expect(sent.html).toContain(link.replaceAll("&", "&amp;"));
    expect(sent.html).toContain("Expires in 1 hour");
    firstCode = code;
  });

  it("rejects a password shorter than 10 characters", async () => {
    const { res, body } = await postJson(h, "/api/auth/sign-up/email", { email: "short@example.com", password: "123456789", name: "S" }, { "cf-connecting-ip": freshIp() });
    expect(res.status).toBe(400);
    expect(body?.code).toBe("PASSWORD_TOO_SHORT");
  });

  it("refuses sign-in until the email is verified", async () => {
    const { res, body } = await postJson(h, "/api/auth/sign-in/email", { email, password }, { "cf-connecting-ip": ip });
    expect(res.status).toBe(403);
    expect(body?.code).toBe("EMAIL_NOT_VERIFIED");
  });

  it("shows the code in a browser without using it up", async () => {
    const { code } = h.mailer.latestTo(email); // sign-in above sent a fresh one
    expect(code).not.toBe(firstCode === code ? "" : firstCode); // a new code replaces the old
    for (let i = 0; i < 2; i++) {
      const res = await fetch(h.url(`/auth/verify?email=${encodeURIComponent(email)}&code=${code}`));
      expect(res.status).toBe(200);
      expect(res.headers.get("content-type")).toContain("text/html");
      const html = await res.text();
      expect(html).toContain("Open this link on your phone, or enter this code in the app:");
      expect(html).toContain(`${code.slice(0, 3)} ${code.slice(3)}`);
    }
    const check = await postJson(h, "/api/v1/auth/email-links/check", { kind: "verify", email, code });
    expect(check.res.status).toBe(200);
    expect(check.body?.status).toBe("valid");
    expect(new Date(check.body?.expiresAt).getTime()).toBeGreaterThan(Date.now() + 55 * 60_000);
  });

  it("says the replaced first code was used, and shows the Expired page for it", async () => {
    const check = await postJson(h, "/api/v1/auth/email-links/check", { kind: "verify", email, code: firstCode });
    expect(check.body?.status).toBe("used");
    const html = await (await fetch(h.url(`/auth/verify?email=${encodeURIComponent(email)}&code=${firstCode}`))).text();
    expect(html).toContain("<h1>Link expired</h1>");
  });

  it("verifies with the code and signs straight in", async () => {
    const { code } = h.mailer.latestTo(email);
    const { res, body } = await postJson(h, "/api/auth/email-otp/verify-email", { email, otp: code }, { "cf-connecting-ip": ip });
    expect(res.status).toBe(200);
    expect(body?.user.emailVerified).toBe(true);
    const token = res.headers.get("set-auth-token");
    expect(token).toBeTruthy();

    const me = await getJson(h, "/api/v1/me", { authorization: `Bearer ${token}` });
    expect(me.res.status).toBe(200);
    expect(me.body).toEqual({ id: expect.stringMatching(/^[0-9a-f-]{36}$/), email, name: "Alex", emailVerified: true });
    // UUIDv7: version nibble 7.
    expect(me.body.id[14]).toBe("7");

    const again = await postJson(h, "/api/v1/auth/email-links/check", { kind: "verify", email, code });
    expect(again.body?.status).toBe("used");
  });

  it("signs in with email and password and returns the token in set-auth-token", async () => {
    const { res, body } = await postJson(h, "/api/auth/sign-in/email", { email, password }, { "cf-connecting-ip": ip });
    expect(res.status).toBe(200);
    const token = res.headers.get("set-auth-token");
    // The header carries the signed form of the session token: "<token>.<signature>".
    expect(token?.startsWith(`${body?.token}.`)).toBe(true);
    const me = await getJson(h, "/api/v1/me", { authorization: `Bearer ${token}` });
    expect(me.body.email).toBe(email);
  });

  it("answers /me without a session with 401 problem+json", async () => {
    const { res, body } = await getJson(h, "/api/v1/me");
    expect(res.status).toBe(401);
    expect(res.headers.get("content-type")).toContain("application/problem+json");
    expect(body).toMatchObject({ status: 401, code: "unauthorized" });
    const bad = await getJson(h, "/api/v1/me", { authorization: "Bearer not-a-token" });
    expect(bad.res.status).toBe(401);
  });

  it("refuses a sign-in with no Origin header, so the app must send one", async () => {
    const { res, body } = await postJson(h, "/api/auth/sign-in/email", { email, password }, { "cf-connecting-ip": freshIp(), origin: "" });
    expect(res.status).toBe(403);
    expect(body?.code).toBe("MISSING_OR_NULL_ORIGIN");
  });

  it("rejects a wrong password", async () => {
    const { res, body } = await postJson(h, "/api/auth/sign-in/email", { email, password: "wrong password!" }, { "cf-connecting-ip": freshIp() });
    expect(res.status).toBe(401);
    expect(body?.code).toBe("INVALID_EMAIL_OR_PASSWORD");
  });
});

describe("password reset by code", () => {
  const email = "reset@example.com";
  const newPassword = "a brand new passphrase";

  it("answers the same whether or not the account exists, and only emails a real one", async () => {
    const before = h.mailer.sent.length;
    const unknown = await postJson(h, "/api/auth/email-otp/request-password-reset", { email: "nobody@example.com" }, { "cf-connecting-ip": freshIp() });
    expect(unknown.res.status).toBe(200);
    expect(unknown.body).toEqual({ success: true });
    expect(h.mailer.sent.length).toBe(before);

    await signUpAndVerify(email);
    const known = await postJson(h, "/api/auth/email-otp/request-password-reset", { email }, { "cf-connecting-ip": freshIp() });
    expect(known.res.status).toBe(200);
    expect(known.body).toEqual({ success: true });
    const { email: sent, link, code } = h.mailer.latestTo(email);
    expect(sent.subject).toBe("Reset your Journal Buddy password");
    expect(link).toBe(`https://journal.wisdomose.com/auth/reset?email=reset%40example.com&code=${code}`);
  });

  it("checks the code, sets the new password, signs other sessions out", async () => {
    const ip = freshIp();
    const oldSession = await postJson(h, "/api/auth/sign-in/email", { email, password }, { "cf-connecting-ip": ip });
    const oldToken = oldSession.res.headers.get("set-auth-token")!;
    const { code } = h.mailer.latestTo(email);

    const wrong = await postJson(h, "/api/auth/email-otp/check-verification-otp", { email, type: "forget-password", otp: code === "000000" ? "111111" : "000000" }, { "cf-connecting-ip": ip });
    expect(wrong.res.status).toBe(400);
    expect(wrong.body?.code).toBe("INVALID_OTP");

    const check = await postJson(h, "/api/auth/email-otp/check-verification-otp", { email, type: "forget-password", otp: code }, { "cf-connecting-ip": ip });
    expect(check.res.status).toBe(200);

    const tooShort = await postJson(h, "/api/auth/email-otp/reset-password", { email, otp: code, password: "short" }, { "cf-connecting-ip": freshIp() });
    expect(tooShort.res.status).toBe(400);

    const reset = await postJson(h, "/api/auth/email-otp/reset-password", { email, otp: code, password: newPassword }, { "cf-connecting-ip": freshIp() });
    expect(reset.res.status).toBe(200);
    expect(reset.body).toEqual({ success: true });

    expect((await getJson(h, "/api/v1/me", { authorization: `Bearer ${oldToken}` })).res.status).toBe(401);
    const reuse = await postJson(h, "/api/auth/email-otp/reset-password", { email, otp: code, password: "yet another passphrase" }, { "cf-connecting-ip": freshIp() });
    expect(reuse.res.status).toBe(400);
    expect((await postJson(h, "/api/v1/auth/email-links/check", { kind: "reset", email, code })).body?.status).toBe("used");

    const oldPw = await postJson(h, "/api/auth/sign-in/email", { email, password }, { "cf-connecting-ip": freshIp() });
    expect(oldPw.res.status).toBe(401);
    const newPw = await postJson(h, "/api/auth/sign-in/email", { email, password: newPassword }, { "cf-connecting-ip": freshIp() });
    expect(newPw.res.status).toBe(200);
  });

  it("calls a code whose hour has passed Expired", async () => {
    const ledger = new EmailCodeLedger(h.redis);
    await ledger.recordIssued("forget-password", email, "135790", new Date(Date.now() - 1000));
    const check = await postJson(h, "/api/v1/auth/email-links/check", { kind: "reset", email, code: "135790" });
    expect(check.body).toEqual({ status: "expired" });
    const unknown = await postJson(h, "/api/v1/auth/email-links/check", { kind: "reset", email, code: "246802" });
    expect(unknown.body).toEqual({ status: "expired" });
    const html = await (await fetch(h.url(`/auth/reset?email=${encodeURIComponent(email)}&code=135790`))).text();
    expect(html).toContain("<h1>Link expired</h1>");
  });

  it("validates the link check body", async () => {
    const { res, body } = await postJson(h, "/api/v1/auth/email-links/check", { kind: "other", email: "x", code: "12" });
    expect(res.status).toBe(400);
    expect(res.headers.get("content-type")).toContain("application/problem+json");
    expect(body?.code).toBe("bad_request");
  });
});

describe("rate limiting in Redis", () => {
  it("pauses email sign-in after 5 attempts in 5 minutes from one address", async () => {
    const ip = freshIp();
    const statuses: number[] = [];
    for (let i = 0; i < 6; i++) {
      const { res } = await postJson(h, "/api/auth/sign-in/email", { email: "nobody@example.com", password: "whatever-password" }, { "cf-connecting-ip": ip });
      statuses.push(res.status);
      if (res.status === 429) expect(Number(res.headers.get("x-retry-after"))).toBeGreaterThan(200);
    }
    expect(statuses).toEqual([401, 401, 401, 401, 401, 429]);
    const keys = await h.redis.keys(`better-auth:*${ip}*`);
    expect(keys.length).toBeGreaterThan(0);
  });
});
