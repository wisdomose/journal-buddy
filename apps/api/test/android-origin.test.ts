import { describe, expect, it } from "vitest";

import { androidApkKeyHashOrigin, normaliseFingerprint } from "../src/auth/android-origin.js";
import { loadEnv } from "../src/config/env.js";
import { TEST_CERT_SHA256 } from "./harness.js";

const baseEnv = {
  DATABASE_URL: "postgres://u:p@localhost:5432/db",
  REDIS_URL: "redis://localhost:6379",
  BETTER_AUTH_SECRET: "x".repeat(32),
  BETTER_AUTH_URL: "https://journal.wisdomose.com",
  RESEND_API_KEY: "re_dummy",
  R2_ACCOUNT_ID: "a",
  R2_ACCESS_KEY_ID: "b",
  R2_SECRET_ACCESS_KEY: "c",
  R2_BUCKET: "d",
};

describe("APK certificate fingerprint", () => {
  // keytool prints colon hex; apksigner (and the CI log) prints plain lower-case hex.
  const plain = TEST_CERT_SHA256.replaceAll(":", "").toLowerCase();

  it("accepts the keytool and apksigner forms alike", () => {
    expect(loadEnv({ ...baseEnv, ANDROID_APK_CERT_SHA256: TEST_CERT_SHA256 }).ANDROID_APK_CERT_SHA256).toBe(TEST_CERT_SHA256);
    expect(loadEnv({ ...baseEnv, ANDROID_APK_CERT_SHA256: plain }).ANDROID_APK_CERT_SHA256).toBe(plain);
    expect(normaliseFingerprint(plain)).toBe(TEST_CERT_SHA256);
    expect(androidApkKeyHashOrigin(plain)).toBe(androidApkKeyHashOrigin(TEST_CERT_SHA256));
  });

  it("refuses anything that is not 32 bytes of hex", () => {
    expect(() => loadEnv({ ...baseEnv, ANDROID_APK_CERT_SHA256: plain.slice(2) })).toThrow(/ANDROID_APK_CERT_SHA256/);
    expect(() => loadEnv({ ...baseEnv, ANDROID_APK_CERT_SHA256: "not-a-hash" })).toThrow(/Invalid environment/);
  });
});
