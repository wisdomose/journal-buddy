import type { Redis } from "ioredis";
import { hashEmailCode } from "./code-hash.js";
import type { OtpType } from "./email-kind.js";

/**
 * A note of every code we email, kept a week, so a link that no longer works can say why.
 *
 * Better Auth deletes a code when it is used and Redis drops it when it expires, so from Better Auth
 * alone "used" and "expired" look the same. The ledger remembers when each code was issued for and
 * until when: a code it knows whose hour has passed is Expired; one it knows that is still inside its
 * hour but no longer accepted was used (or replaced by a newer code); one it doesn't know is treated as
 * Expired. Codes are stored only as digests.
 */
export class EmailCodeLedger {
  static readonly KEEP_SECONDS = 7 * 24 * 60 * 60;

  constructor(private readonly redis: Redis) {}

  private key(type: OtpType, email: string, code: string): string {
    return `journal:email-code:${type}:${email.toLowerCase()}:${hashEmailCode(code)}`;
  }

  async recordIssued(type: OtpType, email: string, code: string, expiresAt: Date): Promise<void> {
    await this.redis.set(this.key(type, email, code), expiresAt.toISOString(), "EX", EmailCodeLedger.KEEP_SECONDS);
  }

  /** When the code stops working, or null if we never issued it (or issued it over a week ago). */
  async expiryOf(type: OtpType, email: string, code: string): Promise<Date | null> {
    const value = await this.redis.get(this.key(type, email, code));
    return value ? new Date(value) : null;
  }
}
