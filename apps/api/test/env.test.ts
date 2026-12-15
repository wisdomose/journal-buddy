import { describe, expect, it } from "vitest";
import { loadEnv } from "../src/config/env.js";
import { TEST_CERT_SHA256 } from "./harness.js";

const required = {
  DATABASE_URL: "postgres://u:p@127.0.0.1:5432/db",
  REDIS_URL: "redis://127.0.0.1:6379",
  BETTER_AUTH_SECRET: "test-secret-test-secret-test-secret-0123",
  BETTER_AUTH_URL: "https://journal.wisdomose.com",
  RESEND_API_KEY: "re_test",
  R2_ACCOUNT_ID: "a",
  R2_ACCESS_KEY_ID: "b",
  R2_SECRET_ACCESS_KEY: "c",
  R2_BUCKET: "d",
  ANDROID_APK_CERT_SHA256: TEST_CERT_SHA256,
};

describe("loadEnv", () => {
  it("treats a variable set to an empty string as unset, so optional ones take their defaults", () => {
    // A .env copied from .env.example leaves names with nothing after the "=".
    const env = loadEnv({ ...required, NODE_ENV: "", PORT: "", FRANKFURTER_URL: "" });
    expect(env.NODE_ENV).toBe("production");
    expect(env.PORT).toBe(3000);
    expect(env.FRANKFURTER_URL).toBe("https://api.frankfurter.dev");
  });

  it("reports an empty required variable as missing", () => {
    expect(() => loadEnv({ ...required, DATABASE_URL: "" })).toThrow(/DATABASE_URL/);
  });
});
