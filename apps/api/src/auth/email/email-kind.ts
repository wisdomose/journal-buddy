/**
 * The two emails that carry a code and a link. Each maps to a Better Auth email-OTP type and to the
 * path of the link, which opens the app through Android App Links (or the browser fallback page).
 */
export type EmailKind = "verify" | "reset";

export const OTP_TYPE = {
  verify: "email-verification",
  reset: "forget-password",
} as const satisfies Record<EmailKind, string>;

export type OtpType = (typeof OTP_TYPE)[EmailKind];

export function kindForOtpType(type: string): EmailKind | null {
  if (type === OTP_TYPE.verify) return "verify";
  if (type === OTP_TYPE.reset) return "reset";
  return null;
}

/** Codes and links last one hour and work once (plan §4). */
export const EMAIL_CODE_TTL_SECONDS = 60 * 60;

export function emailLink(baseUrl: string, kind: EmailKind, email: string, code: string): string {
  const url = new URL(`/auth/${kind}`, baseUrl);
  url.searchParams.set("email", email);
  url.searchParams.set("code", code);
  return url.toString();
}
