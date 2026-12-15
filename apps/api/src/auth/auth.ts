import { passkey } from "@better-auth/passkey";
import { redisStorage } from "@better-auth/redis-storage";
import { Logger } from "@nestjs/common";
import { betterAuth } from "better-auth";
import { APIError } from "better-auth/api";
import { drizzleAdapter } from "better-auth/adapters/drizzle";
import { bearer, emailOTP } from "better-auth/plugins";
import type { Redis } from "ioredis";
import { v7 as uuidv7 } from "uuid";
import type { Env } from "../config/env.js";
import type { Database } from "../db/client.js";
import * as schema from "../db/schema/auth.js";
import { deletionPending } from "../me/deletion-pending.js";
import { androidApkKeyHashOrigin } from "./android-origin.js";
import { hashEmailCode } from "./email/code-hash.js";
import type { EmailCodeLedger } from "./email/code-ledger.js";
import { EMAIL_CODE_TTL_SECONDS, emailLink, kindForOtpType } from "./email/email-kind.js";
import type { Mailer } from "./email/mailer.js";
import { renderCodeEmail } from "./email/templates.js";

export const PASSKEY_RP_ID = "journal.wisdomose.com";
export const PASSKEY_RP_NAME = "Journal Buddy";

export interface AuthDeps {
  env: Env;
  db: Database;
  redis: Redis;
  mailer: Mailer;
  ledger: EmailCodeLedger;
}

const logger = new Logger("BetterAuth");

export function createAuth({ env, db, redis, mailer, ledger }: AuthDeps) {
  const baseURL = env.BETTER_AUTH_URL;

  return betterAuth({
    appName: "Journal Buddy",
    baseURL,
    basePath: "/api/auth",
    secret: env.BETTER_AUTH_SECRET,
    database: drizzleAdapter(db, { provider: "pg", schema }),
    // Sessions, codes, passkey challenges and rate-limit counters. Sessions are also written to
    // Postgres so a Redis restart doesn't sign everyone out.
    secondaryStorage: redisStorage({ client: redis, keyPrefix: "better-auth:" }),
    session: { storeSessionInDatabase: true },
    databaseHooks: {
      session: {
        create: {
          // No new session, by any sign-in route, for an account whose deletion is under way
          // (DELETE /me, PLAN.md §4). Its sessions were all ended when deletion was asked for.
          before: async (session) => {
            if (await deletionPending(db, session.userId)) {
              throw new APIError("FORBIDDEN", { message: "Account is being deleted", code: "ACCOUNT_DELETING" });
            }
          },
        },
      },
    },
    telemetry: { enabled: false },

    emailAndPassword: {
      enabled: true,
      requireEmailVerification: true,
      minPasswordLength: 10,
      maxPasswordLength: 128,
      revokeSessionsOnPasswordReset: true,
      // Reset works through the email-OTP plugin (code + link); this only matches the plan's hour
      // in case Better Auth's own token reset is ever reached.
      resetPasswordTokenExpiresIn: EMAIL_CODE_TTL_SECONDS,
    },
    emailVerification: {
      sendOnSignUp: true,
      // An unverified account trying to sign in gets a fresh code and a 403 EMAIL_NOT_VERIFIED,
      // which sends the app to "Check your email".
      sendOnSignIn: true,
      autoSignInAfterVerification: true,
      expiresIn: EMAIL_CODE_TTL_SECONDS,
    },

    // Only the flows the plan decided on: email + password, passkeys, and codes for verification
    // and reset. Better Auth's other code and token routes are switched off so each job has one path.
    disabledPaths: [
      "/sign-in/email-otp",
      "/email-otp/request-email-change",
      "/email-otp/change-email",
      "/forget-password/email-otp",
      "/request-password-reset",
      "/reset-password",
      "/verify-email",
      "/send-verification-email",
    ],

    plugins: [
      emailOTP({
        otpLength: 6,
        expiresIn: EMAIL_CODE_TTL_SECONDS,
        allowedAttempts: 3,
        storeOTP: { hash: (otp) => Promise.resolve(hashEmailCode(otp)) },
        overrideDefaultEmailVerification: true,
        disableSignUp: true,
        async sendVerificationOTP({ email, otp, type }) {
          const kind = kindForOtpType(type);
          if (!kind) {
            logger.warn(`No email for code type "${type}"`);
            return;
          }
          await ledger.recordIssued(
            type as "email-verification" | "forget-password",
            email,
            otp,
            new Date(Date.now() + EMAIL_CODE_TTL_SECONDS * 1000),
          );
          await mailer.send(renderCodeEmail(kind, email, otp, emailLink(baseURL, kind, email, otp)));
        },
      }),
      passkey({
        rpID: PASSKEY_RP_ID,
        rpName: PASSKEY_RP_NAME,
        // Expected origins are fixed server-side. Credential Manager on Android reports the app's
        // signing-key origin, not the website's, so both are listed (plan §4, passkey spike).
        origin: [new URL(baseURL).origin, androidApkKeyHashOrigin(env.ANDROID_APK_CERT_SHA256)],
        authenticatorSelection: { residentKey: "required", userVerification: "preferred" },
      }),
      bearer(),
    ],

    rateLimit: {
      enabled: true,
      storage: "secondary-storage",
      window: 60,
      max: 100,
      customRules: {
        // "email sign-in is paused for 5 minutes" (Sign in · Too many attempts).
        "/sign-in/email": { window: 300, max: 5 },
        "/sign-up/email": { window: 300, max: 5 },
      },
    },

    advanced: {
      // Better Auth skips its origin (CSRF) check when NODE_ENV is "test"; pin it on so the tests
      // exercise what production does.
      disableOriginCheck: false,
      database: { generateId: () => uuidv7() },
      // Cloudflare sets cf-connecting-ip to the real client; Traefik's X-Forwarded-For holds
      // Cloudflare's address after it, which Better Auth skips when there is more than one.
      ipAddress: { ipAddressHeaders: ["cf-connecting-ip", "x-forwarded-for"] },
    },
  });
}

export type Auth = ReturnType<typeof createAuth>;
