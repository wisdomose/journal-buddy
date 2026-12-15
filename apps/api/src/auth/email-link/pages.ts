import { escapeHtml, groupCode } from "../../common/html.js";
import type { EmailKind } from "../email/email-kind.js";
import { CLOCK_ICON, SMARTPHONE_ICON } from "./icons.js";

/**
 * The page an email link shows when it opens in a browser rather than the app: the
 * `Page — Email link in browser · Verify / Reset / Expired` frames. Plain HTML, no scripts beyond
 * one line that shows the expiry in the reader's own time zone.
 */
const C = {
  rail: "#F5F5F5",
  app: "#FFFFFF",
  tint2: "#EDEDED",
  border: "#E4E4E4",
  text: "#111111",
  sub: "#5F5F5F",
  dim: "#6B6B6B",
  warnBg: "#FFF7E6",
  warnInk: "#8A5300",
};

function layout(title: string, body: string): string {
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<meta name="referrer" content="no-referrer">
<title>${escapeHtml(title)} · Journal Buddy</title>
<link rel="preconnect" href="https://fonts.googleapis.com">
<link href="https://fonts.googleapis.com/css2?family=Geist:wght@400;500;600&display=swap" rel="stylesheet">
<style>
  * { box-sizing: border-box; }
  body { margin: 0; background: ${C.rail}; color: ${C.text}; font-family: Geist, -apple-system, "Segoe UI", Roboto, Helvetica, Arial, sans-serif; }
  main { max-width: 480px; margin: 0 auto; padding: 28px 24px; display: flex; flex-direction: column; gap: 16px; }
  .wordmark { font-size: 18px; font-weight: 600; }
  .icon { width: 48px; height: 48px; border-radius: 24px; background: ${C.tint2}; color: ${C.text}; display: flex; align-items: center; justify-content: center; }
  .icon.warn { background: ${C.warnBg}; color: ${C.warnInk}; }
  h1 { margin: 0; font-size: 24px; font-weight: 500; }
  p { margin: 0; font-size: 15px; line-height: 1.5; color: ${C.sub}; }
  .code { background: ${C.app}; border: 1px solid ${C.border}; border-radius: 14px; padding: 18px 0; display: flex; flex-direction: column; align-items: center; gap: 6px; }
  .code .exp { font-size: 12px; color: ${C.dim}; }
  .code .digits { font-size: 32px; font-weight: 600; letter-spacing: 1px; }
</style>
</head>
<body><main>
<div class="wordmark">Journal Buddy</div>
${body}
</main></body>
</html>`;
}

const TITLE: Record<EmailKind, string> = {
  verify: "Confirm your email",
  reset: "Reset your password",
};

export function openOnPhonePage(kind: EmailKind, code: string, expiresAt: Date | null): string {
  const until = expiresAt
    ? `<span class="exp"><time datetime="${expiresAt.toISOString()}">Expires within 1 hour</time></span>
<script>(function(){var t=document.querySelector("time");var d=new Date(t.getAttribute("datetime"));var hm=d.toLocaleTimeString([], {hour:"2-digit",minute:"2-digit"});var today=d.toDateString()===new Date().toDateString();t.textContent="Expires at "+hm+(today?"":" on "+d.toLocaleDateString());})();</script>`
    : `<span class="exp">Expires within 1 hour</span>`;
  return layout(
    TITLE[kind],
    `<div class="icon">${SMARTPHONE_ICON}</div>
<h1>${TITLE[kind]}</h1>
<p>Open this link on your phone, or enter this code in the app:</p>
<div class="code"><span class="digits">${escapeHtml(groupCode(code))}</span>${until}</div>`,
  );
}

export function expiredPage(): string {
  return layout(
    "Link expired",
    `<div class="icon warn">${CLOCK_ICON}</div>
<h1>Link expired</h1>
<p>Request a new code in the app.</p>`,
  );
}
