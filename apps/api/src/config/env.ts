import { z } from "zod";

/** 32 bytes of hex, either colon-separated as `keytool` prints it or plain as `apksigner` (and the CI log) prints it. */
const sha256Fingerprint = z
  .string()
  .trim()
  .regex(
    /^(?:([0-9A-Fa-f]{2}:){31}[0-9A-Fa-f]{2}|[0-9A-Fa-f]{64})$/,
    "must be a SHA-256 certificate fingerprint: 64 hex digits, with or without colons",
  );

const envSchema = z.object({
  NODE_ENV: z.enum(["development", "test", "production"]).default("production"),
  PORT: z.coerce.number().int().min(1).max(65535).default(3000),
  DATABASE_URL: z.url({ protocol: /^postgres(ql)?$/ }),
  REDIS_URL: z.url({ protocol: /^rediss?$/ }),
  BETTER_AUTH_SECRET: z.string().min(32, "must be at least 32 characters"),
  BETTER_AUTH_URL: z.url({ protocol: /^https?$/ }),
  RESEND_API_KEY: z.string().min(1),
  R2_ACCOUNT_ID: z.string().min(1),
  R2_ACCESS_KEY_ID: z.string().min(1),
  R2_SECRET_ACCESS_KEY: z.string().min(1),
  R2_BUCKET: z.string().min(1),
  /**
   * The S3 endpoint for R2. Defaults to the account's own (https://<R2_ACCOUNT_ID>.r2.cloudflarestorage.com),
   * the only one presigned URLs work on (PLAN.md §11); tests point it at a local S3-compatible server.
   */
  R2_ENDPOINT: z.url({ protocol: /^https?$/ }).optional(),
  ANDROID_APK_CERT_SHA256: sha256Fingerprint,
  /** Frankfurter exchange rates (PLAN.md §2); tests point it at a stub. */
  FRANKFURTER_URL: z.url({ protocol: /^https?$/ }).default("https://api.frankfurter.dev"),
});

export type Env = z.infer<typeof envSchema>;

/** Reads and checks the environment once at startup; a bad value stops the process with every problem listed. */
export function loadEnv(source: NodeJS.ProcessEnv = process.env): Env {
  // A name with nothing after "=" (as .env.example lists them) means unset: optional variables take
  // their defaults, required ones are reported missing.
  const set = Object.fromEntries(Object.entries(source).filter(([, value]) => value !== ""));
  const parsed = envSchema.safeParse(set);
  if (!parsed.success) {
    const problems = parsed.error.issues.map((issue) => `  ${issue.path.join(".")}: ${issue.message}`).join("\n");
    throw new Error(`Invalid environment:\n${problems}`);
  }
  return parsed.data;
}

export const ENV = Symbol("ENV");
