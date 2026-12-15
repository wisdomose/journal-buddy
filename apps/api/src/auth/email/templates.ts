import { escapeHtml, groupCode } from "../../common/html.js";
import type { EmailKind } from "./email-kind.js";
import type { OutgoingEmail } from "./mailer.js";

/**
 * The two code-and-link emails, following the `Email — Verify your email` and
 * `Email — Reset your password` frames. Colours are the app's palette (plan §1); the expiry reads
 * one hour, as the plan decides, where the frames still say ten minutes.
 */
const C = {
  rail: "#F5F5F5",
  app: "#FFFFFF",
  border: "#E4E4E4",
  text: "#111111",
  sub: "#5F5F5F",
  dim: "#6B6B6B",
  black: "#0E0E0E",
  onBlack: "#FFFFFF",
};
const FONT = "Geist, -apple-system, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif";

interface Copy {
  subject: (code: string) => string;
  heading: string;
  intro: string;
  button: string;
  linkNote: string;
  footer: string;
}

const COPY: Record<EmailKind, Copy> = {
  verify: {
    subject: (code) => `Your Journal Buddy code: ${groupCode(code)}`,
    heading: "Confirm your email",
    intro: "Enter this code in Journal Buddy to finish creating your account.",
    button: "Verify email",
    linkNote:
      "The button works for 1 hour and opens the app on Android if it's installed. If you didn't create an account, you can ignore this email.",
    footer: "You're getting this because someone signed up with this address.",
  },
  reset: {
    subject: () => "Reset your Journal Buddy password",
    heading: "Reset your password",
    intro:
      "Someone asked to reset the password for this account. Enter this code in Journal Buddy, or use the button below.",
    button: "Set a new password",
    linkNote:
      "The button works for 1 hour and can be used once. Resetting signs you out on your other devices. If this wasn't you, ignore this email and your password stays the same.",
    footer: "We never ask for your password by email.",
  },
};

export function renderCodeEmail(kind: EmailKind, to: string, code: string, link: string): OutgoingEmail {
  const copy = COPY[kind];
  const grouped = groupCode(code);
  const href = escapeHtml(link);
  const html = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light">
<title>${escapeHtml(copy.subject(code))}</title>
<link href="https://fonts.googleapis.com/css2?family=Geist:wght@400;500;600&display=swap" rel="stylesheet">
</head>
<body style="margin:0;padding:0;background:${C.rail};">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background:${C.rail};">
<tr><td align="center" style="padding:32px 16px;">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:520px;font-family:${FONT};color:${C.text};">
<tr><td style="padding:0 0 20px;font-size:18px;font-weight:600;">Journal Buddy</td></tr>
<tr><td style="background:${C.app};border:1px solid ${C.border};border-radius:16px;padding:32px;">
  <div style="font-size:22px;font-weight:500;margin:0 0 18px;">${copy.heading}</div>
  <div style="font-size:15px;line-height:1.5;color:${C.sub};margin:0 0 18px;">${copy.intro}</div>
  <div style="background:${C.rail};border-radius:12px;padding:18px 0;text-align:center;margin:0 0 18px;">
    <div style="font-size:12px;font-weight:500;color:${C.dim};margin:0 0 6px;">Your code</div>
    <div style="font-size:34px;font-weight:600;letter-spacing:1px;margin:0 0 6px;">${grouped}</div>
    <div style="font-size:12px;color:${C.dim};">Expires in 1 hour</div>
  </div>
  <div style="font-size:14px;color:${C.sub};margin:0 0 18px;">Or open it on this device:</div>
  <a href="${href}" style="display:inline-block;background:${C.black};color:${C.onBlack};font-size:15px;font-weight:500;text-decoration:none;padding:13px 22px;border-radius:10px;margin:0 0 18px;">${copy.button}</a>
  <div style="font-size:13px;line-height:1.5;color:${C.dim};">${copy.linkNote}</div>
</td></tr>
<tr><td style="padding:20px 0 0;font-size:12px;line-height:1.5;color:${C.dim};">Journal Buddy · journal.wisdomose.com<br>${copy.footer}</td></tr>
</table>
</td></tr>
</table>
</body>
</html>`;
  const text = [
    copy.heading,
    "",
    copy.intro,
    "",
    `Your code: ${grouped} (expires in 1 hour)`,
    "",
    `Or open it on this device: ${link}`,
    "",
    copy.linkNote,
    "",
    "Journal Buddy · journal.wisdomose.com",
    copy.footer,
  ].join("\n");
  return { to, subject: copy.subject(code), html, text };
}
