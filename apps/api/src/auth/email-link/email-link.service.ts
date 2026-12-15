import { Inject, Injectable } from "@nestjs/common";
import { AuthService } from "@thallesp/nestjs-better-auth";
import { isAPIError } from "better-auth/api";
import type { Auth } from "../auth.js";
import { EmailCodeLedger } from "../email/code-ledger.js";
import { OTP_TYPE, type EmailKind } from "../email/email-kind.js";

export type EmailLinkStatus =
  | { status: "valid"; expiresAt: Date | null }
  | { status: "expired" }
  | { status: "used" };

/**
 * Says whether an email's code (typed, or carried by its link) still works, without using it up.
 *
 * Better Auth's own check (`checkVerificationOTP`) puts the code back after a match, and counts a
 * miss against the code's three attempts, so this is no easier to guess against than typing codes
 * into the app. When the code doesn't work, the ledger tells Expired from Already used.
 */
@Injectable()
export class EmailLinkService {
  constructor(
    @Inject(AuthService) private readonly auth: AuthService<Auth>,
    @Inject(EmailCodeLedger) private readonly ledger: EmailCodeLedger,
  ) {}

  async status(kind: EmailKind, rawEmail: string, code: string): Promise<EmailLinkStatus> {
    const email = rawEmail.trim().toLowerCase();
    const type = OTP_TYPE[kind];
    if (!/^\d{6}$/.test(code) || !email.includes("@")) return { status: "expired" };

    try {
      await this.auth.api.checkVerificationOTP({ body: { email, type, otp: code } });
      return { status: "valid", expiresAt: await this.ledger.expiryOf(type, email, code) };
    } catch (error) {
      if (!isAPIError(error)) throw error;
    }

    const expiresAt = await this.ledger.expiryOf(type, email, code);
    if (expiresAt && expiresAt.getTime() > Date.now()) return { status: "used" };
    return { status: "expired" };
  }
}
