import type { NestFastifyApplication } from "@nestjs/platform-fastify";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { createApp } from "../src/app.js";
import { Mailer } from "../src/auth/email/mailer.js";
import { ResendMailer } from "../src/auth/email/resend-mailer.js";
import { TestMailbox } from "../src/auth/email/test-mailbox.js";
import { freshIp, getJson, postJson, startHarness, TEST_PASSWORD, type Harness } from "./harness.js";

let h: Harness;
beforeAll(async () => {
  h = await startHarness();
});
afterAll(async () => {
  await h?.close();
});

/** The app as `node dist/main.js` builds it: no mailer override. */
async function bootWithoutOverride(nodeEnv: "production" | "test"): Promise<NestFastifyApplication> {
  const app = await createApp({ ...h.env, NODE_ENV: nodeEnv }, { logger: false });
  await app.init();
  await app.getHttpAdapter().getInstance().ready();
  return app;
}

describe("test mailbox", () => {
  it("serves the latest code sent to an address when NODE_ENV is test", async () => {
    const email = "mailbox@example.com";
    const ip = freshIp();
    const signUp = await postJson(h, "/api/auth/sign-up/email", { email, password: TEST_PASSWORD, name: "Alex" }, { "cf-connecting-ip": ip });
    expect(signUp.res.status).toBe(200);

    const { res, body } = await getJson(h, `/api/v1/test/mailbox/latest?to=${encodeURIComponent(email)}`);
    expect(res.status).toBe(200);
    expect(body.code).toBe(h.mailer.latestTo(email).code);
    expect(body.code).toMatch(/^\d{6}$/);
  });

  it("answers 404 for an address with no email", async () => {
    const { res } = await getJson(h, "/api/v1/test/mailbox/latest?to=nobody%40example.com");
    expect(res.status).toBe(404);
  });

  it("keeps emails in a TestMailbox with NODE_ENV test and no override", async () => {
    const app = await bootWithoutOverride("test");
    try {
      expect(app.get(Mailer)).toBeInstanceOf(TestMailbox);
    } finally {
      await app.close();
    }
  });

  it("does not exist in production: no route, and email goes through Resend", async () => {
    const app = await bootWithoutOverride("production");
    try {
      expect(app.get(Mailer)).toBeInstanceOf(ResendMailer);
      const res = await app.inject({ method: "GET", url: "/api/v1/test/mailbox/latest?to=mailbox%40example.com" });
      expect(res.statusCode).toBe(404);
    } finally {
      await app.close();
    }
  });
});
