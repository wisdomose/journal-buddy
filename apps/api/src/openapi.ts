import { mkdir, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import { buildOpenApiDocument, createApp } from "./app.js";
import { loadEnv } from "./config/env.js";

/**
 * Writes openapi/openapi.json at the repo root from the controllers' decorators. Needs no database
 * or Redis: the app is built but never listens, and both connect lazily.
 */
const env = loadEnv({
  NODE_ENV: "production",
  DATABASE_URL: "postgres://openapi:openapi@127.0.0.1:1/openapi",
  REDIS_URL: "redis://127.0.0.1:1",
  BETTER_AUTH_SECRET: "openapi-generation-only-not-a-real-secret",
  BETTER_AUTH_URL: "https://journal.wisdomose.com",
  RESEND_API_KEY: "unused",
  R2_ACCOUNT_ID: "unused",
  R2_ACCESS_KEY_ID: "unused",
  R2_SECRET_ACCESS_KEY: "unused",
  R2_BUCKET: "unused",
  ANDROID_APK_CERT_SHA256: Array.from({ length: 32 }, () => "00").join(":"),
});
const app = await createApp(env, { logger: false });
const document = buildOpenApiDocument(app);
const out = fileURLToPath(new URL("../../../openapi/openapi.json", import.meta.url));
await mkdir(fileURLToPath(new URL("../../../openapi/", import.meta.url)), { recursive: true });
await writeFile(out, `${JSON.stringify(document, null, 2)}\n`);
await app.close();
console.log(`Wrote ${out}`);
