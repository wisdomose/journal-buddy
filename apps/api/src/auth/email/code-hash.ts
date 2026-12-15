import { createHash } from "node:crypto";

/**
 * How email codes are stored: never in plain text. Better Auth's email-OTP plugin stores this digest
 * (`storeOTP: { hash }`), and the code ledger keys on it, so both agree on one function.
 */
export function hashEmailCode(code: string): string {
  return createHash("sha256").update(code, "utf8").digest("base64url");
}
