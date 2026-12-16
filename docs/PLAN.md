# Journal Buddy: build plan

Status: agreed with the owner on 15 Dec 2026. No code has been written yet.
This document is the source of truth for the build agent and the design agent. Where it is silent, follow
the conventions of the surrounding code and keep things simple. Do not change any decision listed under
"Decisions" without asking the owner. Where something is unclear, ask the owner; don't guess.

## 1. What we are building

Journal Buddy is a personal trading journal for forex/CFD and crypto/futures trading. It is a standalone
product. It shares nothing with any other product.

| Part | Tech | Notes |
|---|---|---|
| Android app | Kotlin + Jetpack Compose, fully native | The only client in v1. Every flow, including sign-in, password reset and reports, lives in the app |
| API | TypeScript: NestJS on the Fastify adapter | The only owner of journal data and the final authority on all calculations |

**Not being built:** a website (desktop or mobile web) and iOS. The `Journal — …`, `Overlay — …`, `Popover — …`, `Dialog — …` and `Web mobile — …` frames in the design file are not built.

The designs are in `design/trading-journal.pen`, which opens in Lemon. The canvas is split into labelled
sections. Prototype links connect the screens, menus and sheets (preview with Ctrl+Enter).

**Built in v1:**

- **Android app (`Mobile — …`):** Sign in, Dashboard, Trades, Log trade, Trade detail, Calendar, Daily review, Search, More, Analytics, Playbook, Setup: London breakout, Compare, Reports, Settings, Accounts, Folder: London session
- **Phone option sheets (`Sheet — …`):** Pick pair, Account, Setup & variant, Change risk, Filter trades, Date range, Screenshot tag, Edit limit, Trade actions, Add to compare, Time zone, Show results in, Session times
- **Android sign-in & account (`Mobile — …`):**
  - Sign in, plus states: Signing in, Wrong password, Too many attempts, Offline, Passkey failed, No passkey
  - Create account, plus states: Invalid email, Password too short, Email in use, Creating
  - Verify email, plus states: Wrong code, Code expired, Verified
  - Forgot password, Forgot password · Sent
  - Set new password, plus states: Don't match, Too short, Done
  - Email link: Checking, Expired, Already used
  - Add passkey, plus states: Added, Couldn't add
  - Session ended, Account & security, Sign out · Unsynced trades, Delete account · Confirm
- **Emails:** `Email — Verify your email`, `Email — Reset your password`


All data in the designs is placeholder (names, balances, the selected time zone, session hours).
Where a design disagrees with this plan, this plan wins; §15 lists the design changes still to come.

### Design system (from the .pen variables)

- **Font:** Geist, bundled in the app. Every piece of text uses it.
- **Neutrals:** canvas `#E6E6E6`, app `#FFFFFF`, rail `#F5F5F5`, tint `#F4F4F4`, tint2 `#EDEDED`, border `#E4E4E4`.
- **Text:** `#111111`, sub `#5F5F5F`, dim `#6B6B6B`.
- **Primary:** black `#0E0E0E` with white text.
- **Results:** gain `#15803D`, loss `#B42318`.
- **Shapes and pattern:** radius 8 for controls and 12 for panels; light neutral panels with 1px borders.
- **Brand:** the wordmark "Journal Buddy" in Geist 600. There is no logo icon, so don't add one.

With one client, these values live in the Android Compose theme and nowhere else. If a website or iOS app is
added later, move them to one tokens file that generates each platform's theme.

### UX rules the owner asked for

- **Log trade has two levels.**
  - First level: pair, direction, entry, stop, target, setup, and a single risk line ("$192 (0.5%) → 1.20 lots", then "2.6R planned · A's 0.5% · within limits").
  - Everything else sits in collapsed rows: rules checklist, screenshots & notes, state of mind, fees/time/session.
- **Playbook variants.** A setup can have variants (A · Base, B, C…), each changing a rule or two. Log trade picks setup and variant together. Playbook shows a per-variant results table, and testing variants show a sample-size goal ("6 of 20 trades").
- **Compare.** Compare 2–4 setups or variants side by side: an equity-in-R line per item by trade number, a metrics table with the best value marked, plain findings, and the rules that differ.
- **Multiple screenshots per trade.** Each has a timeframe tag (H4, M15, M1 exit…) and can be reordered and removed. Picking several at once works.
- **No AI-flavoured or generic visuals.** Follow the design file.

## 2. Decisions

| Area | Decision |
|---|---|
| Repo | One GitHub monorepo. CI on GitHub Actions |
| API | NestJS on `@nestjs/platform-fastify` (not Express), TypeScript |
| Database | Postgres with Drizzle ORM and drizzle-kit migrations. Journal tables in schema `journal`, auth tables in schema `auth` |
| Money and prices | `numeric` in Postgres. `decimal.js` in the API, `BigDecimal` on Android. Never floats |
| Cache and jobs | Redis. Background jobs with BullMQ (`@nestjs/bullmq`) |
| Android | Kotlin + Jetpack Compose. Room for local storage, WorkManager for the offline sync queue |
| Auth | Better Auth inside the API (§4). The app uses Better Auth's bearer session token. No JWTs, no JWKS |
| Sign-in methods | Email + password, and passkeys. Email verification and password reset each work by **both** a 6-digit code and a link that opens the app |
| Email | Resend (sending domain `wisdomose.com`, which must be verified in Resend) |
| Screenshots | Cloudflare R2 through presigned PUT and GET URLs |
| FX rates | Frankfurter (`https://api.frankfurter.dev/v2/rates`), fetched by a daily job. No API key |
| Calculations | The API's calculation module is final. Android keeps a small copy of the preview formulas only. One shared file of test cases keeps the two equal (§5) |
| Offline | The app reads everything offline and can add new things. It never edits synced data offline (§9) |
| Brokers | Not built in v1. The data model and UI keep a place for them. v1 has manual entry and CSV import |
| Hosting | Coolify on the owner's server (§11). No Docker Compose stack, no Caddy |
| Domain | `journal.wisdomose.com` |

### Versions checked on 15 Dec 2026 (use the current release of the same major line)

- **npm:** @nestjs/core and @nestjs/platform-fastify 12.7, @nestjs/swagger 12.1, @nestjs/bullmq 12.0, bullmq 6.7, better-auth, @better-auth/passkey and @better-auth/redis-storage 1.7, @thallesp/nestjs-better-auth 2.8, drizzle-orm 0.45, drizzle-kit 0.31, decimal.js 10.6, uuid 14, @aws-sdk/client-s3 3.x, resend 6.45, ioredis 5.11 (the Better Auth Redis storage needs 5.x), zod 4.6, vitest 5.1. Node 24, pnpm 11.22, TypeScript 6.0 (7.0 is out, but typescript-eslint and @nestjs/cli don't support it yet). Nest 12 and Better Auth are ESM-only, so the API is an ES module.
- **npm (added at M1):** temporal-polyfill 1.0 (Temporal for IANA time zones; see §5), decimal.js 10.6, bullmq 6.7 with @nestjs/bullmq 12.0.
- **Android (recorded at M0):** Android Gradle Plugin 9.5 (built-in Kotlin), Gradle 9.9, Kotlin 2.5.0, Compose BOM 2026.12.00 (Compose 1.13), compileSdk 37.2 (Compose 1.13 and Navigation 2.10 require it), targetSdk 36, minSdk 28, activity-compose 1.13, lifecycle 2.11, navigation-compose 2.10, core-ktx 1.19, DataStore 1.3, Credential Manager 1.6.0, kotlinx-coroutines 1.11, kotlinx-serialization 1.13, OkHttp 5.5, Retrofit 3.0, Lucide icons (com.composables:icons-lucide-android) 2.2, Geist 1.10 (vercel/geist-font, OFL). Current but not used until later milestones: Room 2.8.5, WorkManager 2.12.0, openapi-generator 7.28.0.

## 3. Repository layout

```
journal-buddy/
  apps/
    api/            NestJS (Fastify) API, Better Auth, BullMQ workers
    android/        Gradle project (Kotlin, Compose)
  spec/
    calc-cases/     shared calculation test cases (JSON), read by both test suites (§5)
  openapi/
    openapi.json    emitted by the API (@nestjs/swagger), committed; source for the Kotlin client
  design/
    trading-journal.pen
  docs/
    PLAN.md
  package.json, pnpm-workspace.yaml
```

The BullMQ workers run in the API process at first. Split them into their own Coolify app only if they start
to slow requests down.

## 4. Auth (Better Auth inside the API)

- **Where it runs:** Better Auth is mounted inside the Nest app on its Fastify instance, under `/api/auth/*`.
  - Database: Better Auth's Drizzle adapter, tables in schema `auth`.
  - Base URL: `https://journal.wisdomose.com`.
  - Rate limiting: Better Auth's built-in limiter, stored in Redis (secondary storage), so it survives restarts.
  - **Settled at M0:** mounted with `@thallesp/nestjs-better-auth` 2.8, which does support the Fastify adapter. It mounts the handler on the Fastify instance, sets up Fastify's body parsing itself (Nest's own body parser is turned off), and adds a global guard that reads the session; public routes are marked `@AllowAnonymous()`.
  - Better Auth refuses any POST to `/api/auth/*` that has no `Origin` header. The app sends `Origin: https://journal.wisdomose.com` on every `/api/auth` call. The check is pinned on in config, because Better Auth otherwise skips it when `NODE_ENV=test`.
  - Endpoints the app doesn't use are disabled (`/verify-email`, `/send-verification-email`, `/request-password-reset`, `/reset-password`, `/sign-in/email-otp`, `/forget-password/email-otp`, and the email-change OTP routes). Verification and reset go only through `emailOTP`.
- **Plugins:** email + password (email verification required), `emailOTP` (codes for verification and reset), `passkey`, `bearer`.
- **Sessions on Android:**
  - Sign-in calls `/api/auth/sign-in/email` (or the passkey endpoints).
  - Read the session token from the `set-auth-token` response header, and store it encrypted with the Android Keystore.
  - Send `Authorization: Bearer <token>` on every API call. The API checks the session directly; there is no token exchange.
  - When the session has ended, show `Mobile — Session ended`. Trades logged offline are kept and sync after the next sign-in.
  - Signing out with unsynced trades shows `Mobile — Sign out · Unsynced trades` first.
- **Email verification and password reset** each send one email containing **both** a 6-digit code and a button with a link.
  - Typing the code in the app works.
  - Tapping the link opens the app through **Android App Links** (`https://journal.wisdomose.com/auth/verify?…` and `/auth/reset?…`). The app shows `Email link · Checking`, then the result (`Expired`, `Already used`, or the next step).
  - If the link opens in a browser instead (app not installed, or links not verified), the API serves a plain page saying to open it on the phone with Journal Buddy installed, and shows the code to type in.
  - "Forgot password · Sent" never reveals whether the email has an account.
  - **Expiry:** each code and each link lasts **1 hour** and works **once**. Set Better Auth's expiry options for email verification, password reset and `emailOTP` to match; don't rely on its defaults.
  - **How a link is checked (M0):** the link carries the email and the code. `POST /api/v1/auth/email-links/check` and the browser pages check the code without using it up (Better Auth's `checkVerificationOTP`). Better Auth deletes a code once it is used or replaced, so the API keeps a small Redis record of each code it sent (a hash, kept 7 days) to tell `Expired` from `Already used`. A code allows 3 wrong tries.
  - Signing up again with an email that already has an account answers the same as a new sign-up (Better Auth does this when verification is required), so the app never shows "email in use".
- **Digital Asset Links:** the API serves `https://journal.wisdomose.com/.well-known/assetlinks.json`. It is needed by both App Links and passkeys.
- **Passkeys:** `rpID = journal.wisdomose.com`, `rpName = Journal Buddy`. After the first sign-in the app offers `Mobile — Add passkey`. `Account & security` lists passkeys (device, date added, remove) and can add one.
- **Account deletion:** in the app only, `Mobile — Delete account · Confirm` (type DELETE). Deletes the user, their trades, screenshots (including the R2 objects), setups and reviews.
  - **Settled at M2:** `DELETE /api/v1/me` with an optional `{password}`. It is checked the way Better Auth's own delete-user is checked: the password if one is sent, otherwise a session younger than Better Auth's `freshAge` (one day); failing either answers 403 `wrong_password` or `session_not_fresh`. It records the request in `account_deletions` (from then on Better Auth refuses to start a session, 403 `ACCOUNT_DELETING`, and screenshot upload URLs answer 403 `account_deleting`), ends every session at once and answers 202. A BullMQ job then deletes every R2 object under `users/<id>/`, then the trades, then the Better Auth user, which cascades to every other row (the `account_deletions` row included). The job tries five times; a job that failed every try is removed and queued again when the deletion is requested again, and a daily sweep (04:43 UTC) re-queues every request still in `account_deletions`. There is no web deletion page: the owner is the only user and the app is not on Google Play. If it is ever published there, Play requires a web page for deletion requests too (https://support.google.com/googleplay/android-developer/answer/13327111).
- **Passkey spike (do this first in M0).** Prove that the native Android app can register and sign in with passkeys against Better Auth's passkey plugin.
  - Use Android Credential Manager with the Digital Asset Links file above.
  - Better Auth's docs only cover Expo, not native Android. Two things need confirming:
    1. Which origin the plugin receives from Android (the APK signing-key hash origin, `android:apk-key-hash:…`) and how to allow it.
    2. Which plugin endpoints return registration and authentication options for a non-browser client.
  - If it can't be made to work cleanly, the app ships with email+password only and the owner is told. Don't fall back silently.
  - Android `minSdk 28` is assumed because Credential Manager passkeys need Android 9 or later. Confirm this in the spike.
  - **M0 result (API side proven in tests, phone side not yet run on a device):**
    1. The origin is `android:apk-key-hash:` plus the base64url (no padding) SHA-256 of the APK signing certificate. The API derives it from `ANDROID_APK_CERT_SHA256` and passes it in the passkey plugin's `origin` list next to `https://journal.wisdomose.com`. A test with a software authenticator posing as the app registers and signs in with that origin, and a wrong origin is refused.
    2. Endpoints: `GET /api/auth/passkey/generate-register-options` then `POST /api/auth/passkey/verify-registration` (needs a session less than a day old), and `GET /api/auth/passkey/generate-authenticate-options` then `POST /api/auth/passkey/verify-authentication`, which returns `set-auth-token`. The challenge travels in a signed cookie (`__Secure-better-auth-passkey`), so the app keeps that one cookie between the two calls of each pair.

## 5. Calculations

### Where they live

- **The API's calculation module** (`apps/api/src/calc/`) holds every formula below. It is pure TypeScript with no IO, uses `decimal.js`, and is the final authority. The API recomputes every derived field on create and update, and never trusts client values.
- **Android keeps a copy of only the formulas its offline screens need:** position size, risk amount, planned R, pips, and realized R / gross / net P&L for a trade closed offline, plus session tagging and rate selection (choosing a trade's rate from the cached `GET /fx-rates` rows). Rule breaks, analytics, Compare and reports are computed on the server only.
- **One file of test cases, written once:** `spec/calc-cases/*.json`. Each case is inputs plus expected outputs. The API tests and the Android unit tests both read these files; neither side keeps its own expected values. Cover at least: FX majors, JPY pairs, XAUUSD, an index, crypto in USDT, longs and shorts, partial exits, lot rounding to the size step, a session boundary on each DST change day (London and New York), and trades at 23:59 and 00:01.
- **Rounding and precision are written in the test files, not left to each language's defaults:** 28 significant digits, half-even, after every operation, in the order each file's header writes the formula; sizes always round **down** to `size_step`; money rounds half-even to 2 decimals for display and storage of P&L; R to 2 decimals; pips half-even to 1 decimal; a chosen exchange rate half-even to 10 significant digits. Both copies follow the file.
- **Settled at M1:**
  - Each case file has an `area`, a `rounding` header and a `platforms` list (`api`, `android`). The API runs every file; Android runs the files marked `android`: `position-size`, `r-multiples`, `pips`, `pnl`, `sessions`, `fx-rates`. Server-only: `equity`, `trading-day`, `effective-rules`, `rule-breaks`. Gradle points the Android unit tests at `spec/calc-cases/` itself; nothing is copied.
  - Time zones use **Temporal** (`temporal-polyfill`), the date-time API that is now part of JavaScript and mirrors `java.time` on Android. Node 24 doesn't ship it yet; when Node does, the import becomes the global. (The TC39 champions' `@js-temporal/polyfill` is still a 0.x pre-release; Luxon would mean a second date model beside `java.time`.)
  - Android's copy includes rate selection (`calc/FxRates.kt`), built at M1 for M3's offline Log trade, which chooses from the cached `GET /fx-rates` rows; the `fx-rates` cases are marked for Android.
- CI runs both suites on any change to `spec/calc-cases/`, the API calc module or the Android calc copy. Changing a formula means changing both copies and adding a case, in one pull request.
- **Drift warning:** when a trade syncs, the app compares its preview values with the server's and logs any difference.
- This is a deliberate exception to the "one copy of each fact" rule, chosen by the owner: the copy is small, the server overrides it, and the shared test file enforces it.

### Definitions (dir = +1 long, −1 short)

- `stop_distance = |entry − stop|`
- `planned_r = dir × (target − entry) / stop_distance`
- `realized_r = dir × (exit − entry) / stop_distance`. With partial exits, `exit` is the size-weighted average exit price. R ignores fees.
- **R is measured against the first stop** (`trades.stop_price_initial`, agreed at M1). Moving the stop later (to breakeven, say) changes `stop_price` only; planned and realized R keep the first stop's distance.
- `risk_amount_account_ccy = stop_distance × size × contract_size × rate(quote → account_ccy)`
- **Equity** of an account = `starting_balance + Σ net_pnl of closed trades + Σ deposits − Σ withdrawals`.
- **Risk per trade** is either a percentage of equity or a fixed amount in the account currency. It comes from the trade's setup (or its variant's override, §6). The user can change it for a single trade in `Sheet — Change risk` (Risk %, Risk $ or Lots).
- **A trade with no setup:** Log trade shows a risk field (percentage or fixed amount) in place of the setup's value. It starts empty and the trade can't be saved until it is filled in; the app never guesses a number. No daily limits, rules checklist or rule-break checks apply to it.
- **Position sizing:** `risk_money = equity × risk_pct` (or the fixed amount); `size = risk_money / (stop_distance × contract_size × rate)`, rounded down to the instrument's `size_step`.
- `pips = price_move / pip_size`, as shown next to stop and target in the form (a distance, never negative). A closed trade's result in pips is `dir × (exit − entry) / pip_size`.
- `gross_pnl = dir × (exit − entry) × size × contract_size × rate`, summed over the exits (each exit's own size), then rounded.
- `net_pnl = gross_pnl − commission + swap_or_funding`, from the rounded gross. Commission is a positive cost; swap/funding is signed (negative is paid). For imported trades, the broker's own P&L wins if it is present (`trades.broker_pnl`).
- **Trading day:** starts at midnight in the user's time zone setting.
- **Sessions are built in and not editable.** Each is defined in its own city's time, so it moves correctly when that city changes its clocks, and is shown converted to the user's time zone:
  - Asia: 09:00–18:00 Asia/Tokyo
  - London: 08:00–17:00 Europe/London
  - New York: 08:00–17:00 America/New_York
  - Overlap: the time London and New York share
  - A trade's session is the one containing its entry time. Where London and New York overlap, the session is Overlap. A trade outside every session has no session.
  - Each session includes its start and excludes its end, on every day of the week.
  - **Decided at M1, for the owner to confirm:** Asia (until 09:00 UTC) and London share London's opening: one hour in UK winter (08:00–09:00 UTC), two in UK summer (07:00–09:00 UTC). That time counts as **London**, the session that has just opened.
  - These hours were proposed on 15 Dec; the owner confirms them at M1.
- **Rule breaks.** A trade breaks the rules if any of these is true:
  - one of its variant's effective rules is unchecked;
  - its risk is above the setup's risk per trade (percentage or fixed amount, whichever the setup uses);
  - it was opened after that setup's daily loss stop was hit that trading day. This counts whatever the trade's own result, breakeven included;
  - it goes beyond max trades per day (counted by **opened** time);
  - it was opened within the cool-off after a loss. A breakeven trade is not a loss.

  Limits come from the trade's setup, and the variant's override wins where it sets one. Daily loss stop, max trades per day and cool-off count only that setup's trades in the same account on the same trading day. Trades with no setup have no limits to break.

  **How each is judged (settled at M1, cases in `spec/calc-cases/rule-breaks.json`):**
  - "Same trading day" means the other trade was **opened** on this trade's trading day; every variant of the setup counts.
  - Unchecked: an effective rule (below) with no check, or a check not marked followed. A check on a Base rule doesn't count for a rule the variant replaced.
  - Risk: compared as money. A percentage limit becomes `equity × % ÷ 100` with the account's equity when the trade opened, rounded to 2 decimals; the trade breaks it when its `risk_amount` is larger.
  - Daily loss stop: adding up `realized_r` of those trades closed at or before this one opened, in closing order, the total reached `−daily_loss_stop_r`. A later win doesn't undo it.
  - Max trades per day: more than the limit opened at or before this one, itself included.
  - Cool-off: opened at or after a losing trade closed and before the cool-off ran out. A loss is `realized_r` below 0; 0 is breakeven.
  - A variant's risk override sets risk mode and value together.
- **Effective rules** of a variant: the Base rules with its changes applied. A replaced rule takes the change's wording, and its kind and position when the change sets them. Order is by position; at the same position a Base rule's slot (the Base rule, or the change replacing it) comes before an added rule, then by id.
- **Rates:** use the latest Frankfurter rate on or before the trade date, and store the rate on the trade so results never change later. If the quote currency equals the account currency, the rate is 1. Treat USDT as USD.
  - **Settled at M1:** the trade date is the UTC calendar date of `opened_at`. The daily job stores EUR-based rows (Frankfurter's default base). On the latest date on or before the trade date where the pair can be found, try in order: a stored row for the pair, the inverse of one, a cross through EUR, then a cross through USD. Every leg comes from that one date. The result is rounded to 10 significant digits and stored as `fx_rate_used`; all of the trade's money uses that stored value. Cases: `spec/calc-cases/fx-rates.json`.

Instrument specs (`pip_size`, `contract_size`, `size_step`, `price_precision`, base and quote currency) come from a seeded `instruments` table that the user can edit. Seed at least EURUSD, GBPUSD, USDJPY, GBPJPY, XAUUSD, NAS100, BTCUSDT, ETHUSDT and SOLUSDT, with conventional specs (for example FX contract 100,000 and pip 0.0001, or 0.01 for JPY pairs; XAUUSD contract 100 oz). Mark the seed values as needing the owner's broker check.

## 6. Data model (schema `journal`)

All ids are UUIDv7 (`uuid` package on the API; the app generates its own for anything created offline). Timestamps are `timestamptz` in UTC. Every table has `user_id`, `created_at`, `updated_at`, and a `version int` for optimistic concurrency (except `fx_rates`, which is global and written only by the job).

| Table | Key columns |
|---|---|
| `trading_accounts` | name, broker, platform, account_currency, source (`manual`/`csv`/`bybit`/`binance`/`ctrader`/`mt4`/`mt5`), external_account_id, starting_balance, archived |
| `account_transactions` | account_id, kind (`deposit`/`withdrawal`), amount, at, note. Feed into equity (§5) |
| `instruments` | symbol, asset_class (`fx`/`metal`/`index`/`crypto`), base_ccy (null for indices), quote_ccy, pip_size, contract_size, size_step, price_precision, needs_broker_check. Global rows have no user_id; a user's row with the same symbol shadows the global one for that user |
| `fx_rates` | date, base, quote, rate (global, written by the daily job; EUR-based rows, one per pair per date) |
| `setups` | name, description, sessions[], instruments[], archived, risk_mode (`pct`/`amount`), risk_value, daily_loss_stop_r, max_trades_per_day, cooloff_minutes |
| `setup_rules` | setup_id, kind (`entry`/`skip`), text, position (the Base variant's rules) |
| `setup_variants` | setup_id, key (`A`, `B`, `C`…), name, parent_variant_id, status (`main`/`testing`/`retired`), decide_after_trades (default 20), optional risk-limit overrides (same five columns, null = use the setup's). Every setup has exactly one `main` variant, created with the setup as "A · Base" |
| `variant_rule_changes` | variant_id, setup_rule_id (null for an added rule), action (`replace`/`add`/`remove`), kind, text, position. An added rule needs kind, text and position; a replacement needs text, and keeps the Base rule's kind and position unless it sets them. A variant's effective rules = Base rules with these changes applied |
| `comparisons` | name, items jsonb (2–4 of `{setup_id, variant_id or null for all variants}`), period_from, period_to (saved Compare views) |
| `trades` | account_id, instrument_id, setup_id, variant_id (defaults to the setup's main variant), direction, entry_price, stop_price (now), stop_price_initial (the first stop set; R is measured against it), target_price, exit_price, size, opened_at, closed_at, status (`open`/`closed`), commission, swap_funding, leverage, fx_rate_used, session, risk_mode, risk_value, risk_amount, planned_r, realized_r, gross_pnl, net_pnl, broker_pnl (imports), notes, source, external_id (unique per account when set), import_id (the CSV import that made it), client_updated_at, deleted_at |
| `trade_exits` | trade_id, price, size, at (partial exits) |
| `trade_rule_checks` | trade_id, then exactly one of setup_rule_id (a Base rule as it is) or variant_rule_change_id (a rule the variant added or replaced): the **effective** rule checked. rule_kind and rule_text are snapshots; followed bool |
| `tags` | kind (`mood`/`mistake`), name, position |
| `trade_tags` | trade_id, tag_id |
| `trade_screenshots` | trade_id, object_key, content_type, bytes, width, height, timeframe_label, position, status (`pending`/`ready`) |
| `trade_events` | trade_id, at, kind (`opened`/`stop_moved`/`partial`/`closed`/`note`), data jsonb |
| `daily_reviews` | date, plan_bias, plan_news, plan_limits, went_well, went_wrong, do_differently, sleep, focus, patience (1–5), reviewed_at |
| `folders` | name, filter jsonb (account_ids, sessions, setup_ids, instrument_ids, tag_ids, result), position |
| `user_settings` | keyed by user_id: timezone (IANA name, default `Africa/Lagos`), display_unit (`r`/`money`/`pips`), base_currency, monthly_reports (default true) |
| `reports` | name, period_start, period_end, account_ids, include jsonb, snapshot jsonb, auto bool |
| `sync_runs` | account_id, started_at, finished_at, status, imported, skipped, error (for CSV import now, brokers later) |
| `import_jobs` | account_id, file object key, preset, file name, bytes, mapping jsonb, status, counts (rows, imported, duplicates, failed, skipped), row errors jsonb, error, sync_run_id, started/finished, undone_at |

Session hours are not stored: they are built into the calculation module (§5).

**Settled at M1** (`apps/api/src/db/schema/journal.ts`, migrations in `apps/api/drizzle/`):

- Enums are Postgres enums in schema `journal`; the ones the calculation module also uses (direction, risk mode, rule kind, change action, session) take their values from it.
- Column sizes: prices `numeric(24,10)`, sizes `numeric(24,8)`, money `numeric(20,2)` (stored rounded), commission and swap `numeric(20,8)` (as entered or imported), rates `numeric(30,16)`, R `numeric(12,2)`.
- Trades, rules, variants and setups referenced by trades can't be hard-deleted (foreign keys without cascade): archive the setup instead. Deleting the user removes everything of theirs.
- Full-text search: `trades.search` (notes) and `daily_reviews.search` (all six text fields) are generated English `tsvector` columns with GIN indexes.
- The instruments seed is migration `0002_instruments_seed.sql`: 19 global rows with fixed ids, all `needs_broker_check`.

**Settled at M2** (migration `0003_m2_rules_archive_breaks.sql`):

- `trades.rule_breaks` (enum array of `unchecked_rule`, `risk_above_limit`, `after_daily_loss_stop`, `over_max_trades_per_day`, `in_cooloff`) holds each trade's breaks, kept up to date by the API (§7).
- `setup_rules.archived` and `variant_rule_changes.archived`: a rule or change some trade was checked against is archived instead of deleted, and no longer counts in the effective rules. The one-change-per-Base-rule index covers live changes only.
- A trade's checklist is a snapshot: when it is created, or its setup or variant changes, it gets one `trade_rule_checks` row per effective rule of its variant at that moment (followed or not). Its "unchecked" break is judged against those rows, so editing a variant's rules later never rewrites an old trade.

**Settled at M2, review fixes** (migration `0004_m2_sync_snapshots_replay.sql`):

- A trade keeps a copy of its instrument's specs: `pip_size`, `contract_size`, `size_step`, `price_precision`, `base_ccy`, `quote_ccy`, taken when it is created and again only when its `instrument_id` changes. Editing an instrument later never changes a logged trade's P&L, R or pips. Existing trades were filled from their instrument.
- `daily_reviews.client_updated_at`: the replay key, as on trades.
- Sync bookkeeping (§9): every table above with a `user_id` has `sync_seq bigint`, set by a trigger on every insert and update from the user's counter in `sync_counters (user_id, seq)`. A hard delete writes a row to `sync_tombstones (user_id, entity (table name), entity_id, parent_id, sync_seq, deleted_at)`. Renaming an account, instrument, setup, variant or tag re-stamps the trades that show the name. Tombstones are kept; both tables are cleared when the user is deleted.
- `account_deletions (user_id, requested_at)`: deletions asked for and not finished (§4).

## 7. API (NestJS on Fastify, `/api/v1`, JSON, OpenAPI via @nestjs/swagger)

**Conventions**

- Errors use `application/problem+json`, with a stable `code` field.
- List endpoints use cursor pagination.
- Every update accepts `If-Match: <version>`. If the versions don't match, the API returns 409 with the current server copy.
- Request validation with class-validator DTOs, which also feed the OpenAPI document.

**Settled at M2 (conventions)**

- Ids in paths are UUIDs. JSON fields are camelCase; money, prices, sizes, rates and R are decimal strings.
- Top-level lists (`/accounts`, `/accounts/{id}/transactions`, `/setups`, `/tags`, `/folders`, `/trades`) take `limit` (default 50, at most 200) and `cursor`, and answer `{items, nextCursor}`. `nextCursor` is null on the last page. A parent's own sub-lists (a setup's rules and variants) come whole. `GET /instruments` stays a plain array (a small reference list, built at M1).
- `If-Match` takes `3`, `"3"` or `W/"3"`. A wrong version answers 409, `code: version_conflict`, with the server's copy in `current`. Single-item responses carry `ETag: "<version>"`. On PATCH and DELETE, If-Match is optional. `PUT /trades/{id}` and `PUT /reviews/{date}` need it once the item exists (the §9 rule: an offline write meets the server's copy, and the server's copy wins).
- Every write of a user's data runs in a transaction that first takes a lock for that user (`pg_advisory_xact_lock(hashtextextended(user_id, 0))`). Two writes from one user (the offline queue sending several at once) run one after the other, so rule breaks, counts and positions are worked out from what the other wrote. Other users are not held up.
- Decimal strings are checked against their column: at most the column's decimal places and integer digits (price 10 places, size 8, money 2, commission and swap 8, risk value 8, R 2, leverage 2). A value whose derived numbers (risk, P&L, R) would not fit their columns answers 400 `value_out_of_range`.
- `null` for a field that can't be empty is a 400, like any other invalid value. A field left out is left as it is.
- A cursor the server didn't hand out answers 400 `bad_cursor`.
- In the OpenAPI document every error response is `application/problem+json` (the `ProblemDto` schema, or a conflict schema with `current`); responses that carry a version declare the `ETag` header, and updates declare the `If-Match` request header.
- Things referenced by trades are archived, not deleted. `DELETE /setups/{id}` and `DELETE /setups/{id}/rules/{ruleId}` answer `{outcome: "deleted" | "archived"}`. `DELETE /variants/{id}` retires a variant with trades and refuses the main variant (409 `main_variant`).

**Endpoints**

- `GET /me`, plus `GET/PUT /settings` (time zone, display unit, base currency)
- `GET/POST/PATCH /accounts`, plus `GET/POST/DELETE /accounts/{id}/transactions` (deposits and withdrawals). `GET /accounts` returns each account's current equity
- `GET/POST/PATCH /instruments`
- `GET /fx-rates?from=&to=`: every stored rate row dated `from` to `to` (inclusive; `to` defaults to today UTC, `from` to 6 days before `to`; at most 31 days, else 400). Every row, not each pair's latest, so the app can run the server's own selection (every leg of a cross from one date) over its cache for offline previews. For a trade date `d`, a range from `d − 6` or earlier to `d` or later gives the server's rate, because the job stores every day, weekends included
- `PUT /trades/{id}`: an idempotent create-or-update with a client-generated id, which the offline queue relies on. Also `GET /trades` with filters (account, instrument, session, setup, result, tag, date range, folder_id, q), `GET /trades/{id}` and `DELETE /trades/{id}` (soft delete)
- `POST /trades/{id}/screenshots/upload-url`: returns a presigned R2 PUT URL. The Content-Type is signed, the size is limited to 10 MB, and the URL expires in 10 minutes.
- `POST /trades/{id}/screenshots/{sid}/confirm`, `PATCH` (timeframe label and position), `DELETE`
  - Screenshot reads return short-lived presigned GET URLs.
- `GET/POST/PATCH/DELETE /setups` (including the setup's risk limits), plus `/setups/{id}/rules` (with reorder)
- **Variants:** `GET/POST /setups/{id}/variants`, `PATCH/DELETE /variants/{id}` (rename, rule changes, risk-limit overrides, status), `POST /variants/{id}/promote` (makes it `main`, the old main becomes `testing`). The rules checklist for a trade is the effective rule list of its variant
- **Compare:** `GET /compare?items=setup:<id>|variant:<id>,…&from=&to=` (2–4 items). Returns, per item: trades, win rate, average R, net R, profit factor, worst dip (max drawdown in R), rules followed %, best session, and the cumulative-R series by trade number. For two variants of one setup it also returns the rule differences. It also returns plain-language findings from fixed rules (e.g. "higher average R", "smaller worst dip", "only N of the decide-after trades"), not from an AI model. `GET/POST/DELETE /comparisons` for saved views
- `GET/POST/PATCH/DELETE /tags`, `/folders`
- `GET/PUT /reviews/{date}`
- **Analytics:**
  - `GET /analytics/summary` (net, win rate, average R, rule breaks, equity curve plus "if rules followed" curve)
  - `GET /analytics/breakdown?by=session|setup|instrument|weekday|hour`
  - `GET /analytics/distribution`
  - `GET /analytics/mistakes`
- **Calendar:** `GET /calendar?month=`
- **Search:** `GET /search?q=`, which searches trades, notes and reviews (Postgres full-text)
- **Reports:** `GET/POST /reports`, `GET /reports/{id}` (the report's data), `GET /reports/{id}/export.csv`. The PDF is made on the phone (§8)
- **CSV import:** `POST /imports` (upload URL plus column mapping), `GET /imports/{id}`, `POST /imports/{id}/undo`
- **Health:** `GET /healthz`
- **Added at M2:** `GET /sync?since=` (§9), `GET /accounts/{id}`, `DELETE /me` (§4), `POST /setups/{id}/rules/reorder`, `POST /tags/reorder`, `POST /folders/reorder`, `GET /folders/{id}`, `GET /dashboard`, `DELETE /reports/{id}`, `POST /imports/{id}/start`. `GET /analytics/breakdown` also takes `by=variant|direction`.

**Settled at M2 (what the endpoints do)**

- `GET/PUT /settings`: created with the defaults (Africa/Lagos, `r`, USD) on first read. `PUT` replaces all three. The zone must be an IANA name. The response also carries `sessionTimes`: today's built-in sessions on the user's clock, for the read-only Session times sheet. A new zone moves trading days, so every trade's rule breaks are recomputed.
- Accounts carry `equity`, `closedNet`, `deposits`, `withdrawals`, `closedTrades` and `openTrades`, computed by the calculation module. `accountCurrency` can change only while the account has no trades. Changing the starting balance or a deposit/withdrawal keeps logged trades' numbers, and re-judges their risk limits.
- `POST /instruments` adds the user's own row. `PATCH` on a global row creates the user's own copy with the changes: a new id, shadowing the global row for that user only. Logged trades keep the instrument they had.
- Setups: `POST` creates the Base rules and the main variant "A · Base". Responses carry each variant's limit overrides, its effective `limits`, its rule changes, its `effectiveRules` (the Log trade checklist) and `stats`; the setup carries `stats` too. Stats count closed, live trades: `trades`, `wins`, `losses`, `breakeven`, `winRate`, `avgR`, `netR` and `rulesFollowedPct` (closed trades breaking no rule). Testing progress is `stats.trades` of `decideAfterTrades`.
- Variants: `POST /setups/{id}/variants` makes a `testing` variant with the next free key. It copies its parent's (default: the main variant's) rule changes and overrides, and the request's fields win. `PATCH` takes `ruleChanges` as the full set (`{id?, action, setupRuleId?, kind?, text?, position?}`; an existing change keeps its id). `promote` makes the variant main and the old main `testing`. Changing limits (setup or variant) re-judges that setup's trades.
- Folders save a filter `{accountIds, instrumentIds, sessions, setupIds, variantIds, tagIds, result, ruleBroken, lastDays}` (camelCase, any subset), and report how many trades they hold.
- `GET /reviews/{date}` always answers 200: `exists: false`, `version: 0` and empty fields when nothing is saved yet. It also returns the day's trades (`day.trades`, `day.closed`, `day.netR`, `day.tradeIds`). `PUT` writes the whole review; fields left out become empty, and `reviewedAt` is sent by the app ("Mark reviewed"). It needs `clientUpdatedAt`; the same value again answers 200 with the stored review and changes nothing (a replay), as on trades.

**Trades (settled at M2)**

- `PUT /trades/{id}` takes the whole trade: `accountId`, `instrumentId`, `setupId?`, `variantId?` (default: the main variant), `direction`, `entryPrice`, `stopPrice` (the stop now), `targetPrice?`, `size`, `riskMode?`/`riskValue?`, `openedAt`, `exits[]` (the full set, each `{id, price, size, at}` with a client UUIDv7), `commission?`, `swapFunding?`, `leverage?`, `notes?`, `tagIds?` (the full set), `ruleChecks?` (`{setupRuleId | variantRuleChangeId, followed}`) and `clientUpdatedAt`. Left out: `tagIds` and `ruleChecks` stay as they are. A rule missing from a sent `ruleChecks` is not followed.
- **Size vs risk:** the client sends `size`. The server keeps it if it is above 0 and a multiple of the instrument's `size_step` (else 400 `size_off_step`), and computes `riskAmount` from it at the first stop. `riskMode`/`riskValue` record what the size was worked out from, and are required without a setup. A size that risks more than the setup allows is a rule break (`risk_above_limit`), not an error, so a trade logged offline always syncs.
- The first stop sent becomes `stopPriceInitial` and never changes; a different `stopPrice` later is a stop move. Only the first stop can't equal the entry; a stop moved to breakeven can.
- A trade is `closed` once its exits add up to its size. `closedAt` is the last exit, and `exitPrice` the size-weighted average. Realized R and P&L are set only when it is closed. Exits adding up to more than the size are refused. Exit ids are global: an id another trade already uses answers 409 `exit_id_taken`.
- The size step, pip size, contract size and quote currency come from the trade's own copy of its instrument's specs (§6), refreshed only when `instrumentId` changes.
- `fx_rate_used` is chosen once with `FxRatesService.chooseStoredRate`, after `ensureRates` when the stored rows don't resolve the pair. It is kept unless the trade date, the instrument's quote currency or the account currency changes. No rate at all answers 503 `fx_rate_unavailable`, so the queue retries.
- Replay: a PUT whose `clientUpdatedAt` equals the stored one answers 200 with the trade as it is. A PUT for a trade that exists needs `If-Match` with its version, else 409 with `current`; so does one for a deleted trade. Someone else's id answers 404.
- Events are written by the server from what changed: `opened` on create, `stop_moved` `{from, to}`, `partial` for each new exit that doesn't close the trade, `closed` `{exitPrice, realizedR}`, and `note` `{text}` when the notes change.
- Rule breaks are recomputed in the same transaction for every trade the write reaches: the trades of the old and new (account, setup) on the old and new trading days. When a trade closes or was closed, the whole account's trades are re-judged too, because equity moves: the old account's as well as the new one's when a closed trade moves. Equity at each trade's opening is worked out once per account (sorted, summed as it goes), so re-judging a 2,000-trade account takes well under two seconds, and the changed breaks are written in one statement. Recomputing changes no version.
- `GET /trades` filters: `accountId`, `instrumentId`, `session`, `setupId`, `variantId`, `tagId` (repeat the parameter or comma-separate), `result` (`win`/`loss`/`breakeven`/`open`, by realized R), `ruleBroken`, `from`/`to` (trading days in the user's zone), `folderId` (adds the folder's filter) and `q` (notes, `websearch_to_tsquery`). It answers `{items, nextCursor, summary}`, newest opened first; `summary` is counted over every match. Each trade carries everything Trade detail shows: names, pips, `result`, `ruleBreaks`, its checklist, exits, tags, screenshots (with read URLs) and events. `DELETE` is a soft delete.
- Screenshots: `POST /trades/{id}/screenshots/upload-url` takes `{id (client UUIDv7), contentType (image/png, image/jpeg, image/webp), bytes (≤ 10 MB), timeframeLabel?}`. It creates a `pending` row and returns a presigned PUT, with Content-Type and Content-Length signed, valid 10 minutes. Asking again for a pending screenshot gives a fresh URL; if the type changed, the object already sent under the old type's key is deleted. A trade holds at most 20 screenshots (409 `too_many_screenshots`), and a user at most 2 GB of them, counted from the declared sizes of pending and ready rows (413 `storage_quota_exceeded`). A new screenshot goes last. Objects live under `users/<userId>/trades/<tradeId>/`. `confirm` HEADs the object and checks the size against the one declared. It then reads the first 128 KB with `image-size` for the type and dimensions; a mismatch deletes the object (400). `PATCH` sets the label and/or moves the screenshot to `position` (the others shift). `DELETE` removes the object. Read URLs last 15 minutes.
- Jobs: queue `screenshots` runs daily at 03:17 UTC and removes rows still `pending` after 24 hours, with their objects. Queue `account-deletion` serves `DELETE /me`.
- R2: `R2_ENDPOINT` (optional) overrides the S3 endpoint, which defaults to `https://<R2_ACCOUNT_ID>.r2.cloudflarestorage.com`. Tests use an S3-compatible server (`adobe/s3mock`).

**Dashboard, analytics, Compare, calendar, search, reports and imports (settled at M2)**

- **Common to all of them:** the filters are `accountId`, `setupId`, `variantId`, `instrumentId`, `session` (repeat or comma-separate), `from`/`to` and `folderId`, as on `GET /trades`. A period is trading days on the user's clock and takes the trades *opened* in it, as `GET /trades` and reviews do; weekdays and hours are the user's too. Results come in all three units, `{r, money, pips}`, with `units {displayUnit, currency}`, and the app shows the one the user picked. Money is in the user's base currency: each trade's net P&L × the stored rate from its account currency on its closing date (UTC). A missing rate is fetched once per request (`ensureRates`); a trade still without one is left out of every money total and curve (never guessed), and each amount says how many it left out (`unconvertedTrades`); R and pips still count it. Win rate counts every closed trade; the R figures count trades with R. A trade's result is the sign of its realized R, else of its net P&L in its account's own currency (an imported trade without a stop; converting can't change the sign, and it is always known), else of its pips, so wins + losses + breakeven = trades. The formulas are `calc/analytics.ts`, with cases in `spec/calc-cases/analytics.json`: profit factor is in R (null with no losing R; in Compare such an item with winning R is the best), expectancy is the average per closed trade, worst dip is the deepest fall of the running R below its high (the start counts as 0), and a breakeven ends a streak.
- `GET /dashboard?period=week|month&date=` (+ `accountId`): the period's summary, the equity curve from the 1st of the month the period starts in to the period's end (as the design draws it; a week across two months starts at the earlier 1st), the latest five trades, what needs attention (closed trades missing notes or a screenshot; days with trades and no review marked done), results per setup, the trade count and the last finished import or sync.
- `GET /analytics/summary`, `/breakdown?by=session|setup|variant|instrument|weekday|hour|direction` (sessions, weekdays 1–7 and hours 0–23 are always all listed, empty ones too; the others by net R), `/distribution?width=0.25|0.5|1` (each bin `[k × width, (k + 1) × width)`, named by its lower edge, k = floor(R ÷ width), so all bins are the same width; empty bins between included) and `/mistakes` (mistake tags, each rule-break kind, and each checklist rule not followed, with what their trades made, costliest first).
- `GET /calendar?month=YYYY-MM`: Monday to Sunday weeks around the month, each day with its trades, wins, losses, net, result, rule breaks and review state. A day's result (its colour) is the sign of its net R when every closed trade that day has R; when one has none (an import without a stop), R can't be summed, so it is the sign of the day's net money, the figure shown; and null when that money leaves a trade out (no rate) or nothing closed; week totals over all seven days; month totals over the month's own days. `from`/`to` are refused (the month is the period).
- `GET /compare`: as above. A `setup:` item is the whole setup, a `variant:` item one variant; each id must be the user's (404). `best` names the best item(s) per metric. Findings: for average R, worst dip, win rate and rules followed, the leader against the runner-up when it is strictly ahead; a testing variant short of its decide-after count; an item with no trades. Each finding has a `kind` and its values, so the app can word it itself; `text` is the English line. Rule differences pair the two variants' checklists by the Base rule each line is or replaces; added rules pair by kind and wording. Saved comparisons store `{setupId, variantId}` items and an optional period.
- `GET /search?q=&limit=`: every word must match, each as a prefix (`to_tsquery('english', 'word:*')`), against trade notes, the symbol (also by plain prefix), setup and variant names, and tag names; then reviews (all six fields) and tags. Ranked by `ts_rank` plus weight for a symbol, setup or tag hit; snippets from `ts_headline`.
- **Reports:** `POST /reports {name, periodStart, periodEnd, accountIds?, include?}` stores a snapshot of the numbers as they are then (summary, breakdowns by session, setup and instrument, mistakes, days, trades), so a report doesn't change when trades do. The snapshot is bounded whatever the period: the equity curve is thinned to 500 points, and the trade list holds the latest 1,000 with the fields the report shows (`tradesTotal` counts them all). `include` leaves sections out of the snapshot. `GET /reports/{id}/export.csv` is the report's trades still live, read now (the period's trades in its accounts that existed when the report was made, by `created_at`): every stored field, numbers exactly as stored (money unrounded beyond its column), a UTF-8 byte order mark first (so Excel reads it as UTF-8), RFC 4180 quoting, CRLF, and a text cell starting with `= + - @` prefixed with `'` (spreadsheet formula injection).
- **Monthly reports:** `user_settings.monthly_reports` (default on, in `GET/PUT /settings` as `monthlyReports`). Queue `reports` runs hourly (:07 UTC) and makes, for every user with it on, last month's report on their own clock, named "November 2026", unless one exists or the month had no trades. So it appears in the first hour of the 1st where the user is, and a missed run is made up by the next. A unique index on (user, period start) for automatic reports stops duplicates.
- **CSV import:** `POST /imports {accountId, preset, mapping?, bytes, fileName?}` answers the import and a presigned PUT (`text/csv`, size signed, ≤ 10 MB, 10 minutes, key `users/<id>/imports/<importId>.csv`). The app uploads, then calls `POST /imports/{id}/start`, which checks the upload and queues the job (the import id is the job id, so starting twice is harmless). `GET /imports/{id}` gives the status, `rows`, `imported`, `duplicates`, `failed`, the first 500 row errors `{row (file line), code, detail}` (a quoted cell is cut to 200 characters) and a whole-file `error`. Each import writes a `sync_runs` row. The file is deleted when the job ends.
  - **Runs that stop (settled at M2 review):** the job tries three times (30 s, then 60 s apart). A run is safe to repeat: one that finds its import already `running` resumes it, and the trades an earlier try wrote are found by their external ids and counted as imported, not duplicates (each trade records its `import_id`). After the last try an import that had started is marked failed ("Import stopped"); one that never started stays `pending`, and `start` removes the dead job before queuing a new one. Queue `imports-sweep` runs every 15 minutes: it marks failed any import `running` for over 30 minutes with no live job, and removes imports still `pending` after 24 hours, with their files.
  - **Undo (settled at M2 review):** `POST /imports/{id}/undo` (409 `import_not_finished` while pending or running) soft-deletes the trades the import made, clears their external ids so the same file can be imported again (with another time zone, say), recomputes the account's rule breaks and sets `undoneAt`. Trades the user had already deleted one by one keep their ids, so they stay out of later imports as before. Doing it twice changes nothing.
  - Presets `mt4`, `mt5`, `ctrader`, `bybit`, `binance` are column mappings for those exports (MT4/MT5 history report saved as CSV, cTrader History, Bybit derivatives Closed P&L, Binance Futures Position History); `custom` sends its own. A mapping is `{columns: field → header ("Price#2" for a repeated header, "*" as a wildcard, at most 3 per pattern, matched left to right without regular expressions; "a|b" for either header), timeZone (the file's clock), dateFormat, directionOf (opening/closing side), feesPaidAre, pnlIncludesFees, decimalComma, sizeIn, symbols (file → journal)}`; a request's fields override the preset's.
  - **The file's clock (settled at M2 review):** an IANA zone, or `broker:new-york-close`, the usual MetaTrader server clock: New York time + 7 hours, so UTC+2, and UTC+3 while the US is on summer time (it follows the US dates, not Europe's). MT4 and MT5 imports must say which (400 `timezone_required`): their exports carry the broker's server time and no zone. The others default to UTC (Bybit's header says UTC+0; Binance's and cTrader's are unconfirmed).
  - **Numbers (settled at M2 review):** separators are strict, so a misread file fails rather than importing wrong numbers. Without decimal commas a comma is only a thousands separator (`1,234,567.5`); with them a dot is only one (`1.234.567,5`); any other number with a comma is a row error `bad_number`. `decimalComma` left out is worked out: a semicolon-separated file whose number cells read like `1,10` has them. Each row is then checked against its instrument: prices with at most the instrument's precision + 2 decimals and within a factor of 20 of a reference (the user's latest trade of the instrument, else, for a currency pair, the stored rate on the file's last day), else `implausible_price`; and a size that is a whole number of the instrument's size steps, else `bad_size`. `sizeIn` says what the size counts: `lots`, `units` (divided by the contract size) or `auto` (a cell's own "Lots" or asset suffix says; a plain number of 1,000 or more on a contract of 1,000 or more is units, else lots). A broker id over 128 characters is a row error `bad_external_id`.
  - **Preset sources (M2 review):** Binance's own FAQ names the Position History fields (Symbol, Margin Mode, Side, Open Time, Close Time, Entry Price, Average Closing Price, Closing PnL, Max Open Interest, Closed Volume) but not the export's headers, units or whether Closing PnL is after fees. Bybit's old Closed P&L export headers (Contracts, Closing Direction, Qty, Entry Price, Exit Price, Closed P&L, Exit Type, Trade Time(UTC+0); no open time) are confirmed only by a third party (Cryptact), and the Unified Trading Account export may differ. cTrader's History columns are confirmed by cTrader's own import error and a third party (ID, Order ID, Symbol, Opening/Closing Direction, Opening/Closing Time, Entry/Closing Price, Closing Quantity, …, Swap, Commissions, Gross, Net), but not whether Net carries the currency in brackets or whether quantity is lots or units, so the preset accepts both. MetaTrader's history report is HTML or Excel, not CSV; the MT4/MT5 columns are as the terminal's report shows them, saved as CSV by the user. **Each preset needs a real file from the owner** to confirm it; until then the fixtures in `apps/api/test/fixtures/imports` are hand-written. The header row is found within the first 30 lines; the delimiter is the commonest of comma, semicolon and tab there. Rows that aren't buy/sell (balance, deposits, pending orders) are skipped and not counted. Symbols lose separators and suffixes (`eur/usd.pro` → `EURUSD`), then the user's own instrument wins over the global one.
  - Each row becomes a trade through the same write as `PUT /trades` (derived fields, rate with `ensureRates` for old dates, rule breaks, sync numbers), with one exit at the close, `source` the preset (`csv` for custom), no setup and no risk setting. The broker's P&L, when the file has one, is the trade's net (MT: profit + commission + swap + taxes). The file's stop is the *last* stop, so it is used only when it is still on the losing side of the entry; otherwise, and when there is none (most exports), the trade has no stop, no risk and no R. That is the one way a trade gets no stop: `PUT /trades` still requires it, and `TradeDto.stopPrice` is nullable for this case. Without an open time (Bybit) the close time is used.
  - Duplicates are found by `external_id` per account, deleted trades included, so a trade deleted in the journal isn't brought back. Without an id column (Bybit, Binance) the id is a hash of symbol, side, times, prices and size; rows alike in all of them are told apart by their order in the file (`…:2` for the second), so true duplicate fills both import and importing the file again finds both. Rows with an unknown instrument, a bad number or date, an open position or a refused trade are listed and the rest import.
- OpenAPI: every JSON number is whole, so the document writes them `integer`/`int64`; operation ids are controller + method (`tradesPut`), which the Kotlin client uses as method names.

**Outside `/api/v1`:** `/api/auth/*` (Better Auth), `/.well-known/assetlinks.json`, `/auth/verify` and `/auth/reset` (browser fallback pages for email links).

**Background jobs (BullMQ on Redis)**

- Daily FX rates fetch at 22:30 UTC (built at M1): a BullMQ job scheduler on queue `fx-rates`. It asks Frankfurter's `/v2/rates?base=EUR&quotes=…&from=…&to=…` for every currency an instrument quotes in, an account or setting uses, plus USD, GBP, JPY, CHF, CAD, AUD and NZD (USDT counts as USD; codes Frankfurter doesn't know are skipped). Planned per currency: a currency with no row on or before 30 days ago (the first run, or a currency newly needed by an account, setting or instrument) is fetched from 30 days ago; the rest are re-fetched from 3 days before their own latest stored date (at most a year back), because blended rates can still shift. Currencies with the same range share one request. Rows are upserted, so a run can repeat safely. Five tries, 1, 2, 4 and 8 minutes apart.
  - `FxRatesService.ensureRates(currencies, fromDate)` fetches on demand what is missing before a currency's first stored row (all of it, up to today, for a currency with none), a year per request: for CSV imports of old trades (M2). `chooseStoredRate(from, to, on)` is the server's rate for a trade, `chooseRate` over the stored rows.
- Monthly auto-report on the 1st (queue `reports`, hourly, see above)
- Remove screenshot objects still `pending` after 24 hours
- CSV import processing (queue `imports`, one at a time, three tries); `imports-sweep` every 15 minutes (stuck runs failed, imports never started removed after 24 hours)
- Account deletion (from the app): remove rows and R2 objects
- Later: broker sync

## 8. Android app

- **Screens:** follow the `Mobile — …` and `Sheet — …` frames. Bottom tab bar (Home, Trades, Calendar, More) with Log trade as a bottom sheet. Analytics, Playbook, Compare, Reports, Settings, Accounts, Search and folders are reached from More.
- **Sign-in and account:** every `Mobile — …` sign-in and account frame (§1, §4). The app handles the App Links for verification and reset.
- **Accounts:** each account shows its equity, and lets the user record deposits and withdrawals and edit the starting balance (design to come, §15).
- **Reports as PDF:** the report screen is laid out for printing and saved through Android's print framework (`PrintManager`, "Save as PDF"). No server-side PDF.
- **Calculations:** previews use the app's copy of the preview formulas (§5).
- **Generated API client:** Kotlin, from `openapi/openapi.json` via openapi-generator 7.28.0 (`kotlin`, `jvm-retrofit2`, kotlinx.serialization, coroutines; `pnpm clients`, config `openapi/kotlin-client.yaml`, version pinned in `openapitools.json`). Only the API interfaces, the models and `CollectionFormats.kt` are generated, into the `:api-client` Android library module (`apps/android/api-client/src/main/kotlin`, package `com.wisdomose.journalbuddy.api`), committed. Its own module so regeneration replaces that tree and nothing else, and it compiles once while the app changes. The app builds its own Retrofit (`data/api/Http.kt`) and calls `retrofit.create(MeApi::class.java)` etc. Ids and dates are `String`, decimals `String`, whole numbers `Long`. The module's consumer R8 rule keeps the models' serializers.
- **Text:** all strings in Android string resources.

## 9. Offline (Android)

**Rules agreed with the owner:**

- Offline, the app can **read** everything it has stored.
- Offline, it can **add**: log a new trade, close an open trade (add its exit), add screenshots to a trade, write a daily review for a day that has none.
- Offline, it can **edit only what was added offline and has not synced yet.** Anything already synced is read-only until the phone is back online.
- If an offline close or addition meets a trade that was changed on the server meanwhile, the **server's copy wins**, and the offline version is kept as a dismissible note on the trade so nothing is lost.

**How:**

- Room holds trades, screenshots (local file path and upload state), instruments, fx_rates, setups (with risk limits and variants), tags, accounts with equity, and settings.
- New items are written locally first with a client UUIDv7 and a `pending` flag.
- A WorkManager job (network-constrained, with backoff) sends `PUT /trades/{id}` with `If-Match`, then uploads pending screenshots (get the upload URL, PUT to R2, confirm), then replaces local derived fields with the server's response.
- Lists show a small "not synced" marker on pending items.

**Settled at M2: `GET /api/v1/sync?since=<cursor>&limit=`**

- What changed or was deleted for the signed-in user since the cursor; without `since`, everything (a first sync). It answers `{cursor, hasMore, trades, accounts, transactions, setups, tags, folders, instruments, settings, reviews, deleted}`. Each changed thing is sent whole and as it is now, in the same shape as its own endpoint: a trade with its exits, checklist, tags, screenshots (metadata and read URLs), events and breaks; an account with its equity; a setup with its rules, variants and effective rules. `settings` is null when unchanged. `deleted` lists `{type, id}` for trades (soft-deleted ones too), accounts, transactions, setups, tags, folders and instruments that are gone.
- How nothing is missed: every write takes the next number from the user's counter (§6), and the counter row stays locked until the write commits, so numbers become visible in order. A sync reads in one `REPEATABLE READ` snapshot: the rows and tombstones numbered after the cursor, in order, up to `limit` (default 500, at most 1000) of them. It sends what they belong to (a changed exit sends its trade, a changed rule its setup) and hands back the last number it covered as the new cursor. A write still in flight when a sync reads has a number above that cursor, so the next sync gets it. A changed trade also resends every account, setup and folder (their totals move) and the review of its trading day.
- `hasMore: true` means call again with the new cursor at once; a large first sync comes in pages. The global instruments come on a first sync and again only when they change (the cursor carries a stamp of them).
- The cursor is opaque. One the server didn't make answers 400 `bad_cursor`; the app then starts again with a first sync.
- Known gap: a review's day totals for a day a trade moved away from are resent only when that day's review or one of its trades changes; the app recomputes day totals from its trades.

**Settled at M3 (Android):**

- **Store:** Room keeps each server object whole as its JSON (`body`), with the columns lists filter and sort on beside it. Every write made on the phone is an outbox row (its kind, its body, the server version it started from, pending, sent or failed), and the item it changes shows as not synced until the server answers. After a 409 the phone's version is kept as a conflict note beside the trade. Screenshots keep their local file and upload step.
- **Down:** pages of `GET /sync`, each applied in one Room transaction (changes, then tombstones, then the cursor). A pending item is never overwritten by a page. It runs when the app opens, on pull-to-refresh, after every successful upload, every 5 minutes while the app is in front, and when the connection comes back. The first sync shows its progress. `bad_cursor` starts a first sync again.
- **Up:** one WorkManager chain (network-constrained, exponential backoff): trades (`PUT` with `If-Match` and `clientUpdatedAt`), then screenshots (upload URL, `PUT` the bytes with exactly the signed `Content-Type`, confirm), then reviews, then a sync down. Unsent writes to one item are merged into a single `PUT`. 401 stops and ends the session; 409 `version_conflict` saves the server's copy and keeps the phone's as the note; 429, 5xx and `fx_rate_unavailable` retry later; anything else marks the item failed, still shown as not synced.
- **Online only:** editing or deleting a synced trade, accounts and their deposits, withdrawals and starting balance, setups, settings, passkeys, password and account deletion. They call the API, then sync down. The Dashboard, the Calendar month and a folder's trades come from their endpoints and are cached on the phone, so they still show offline what was last seen.
- **Signing out** with unsynced trades warns first and deletes them only if the user goes on. The "session ended" screen counts them too.
- **Previews:** the Log trade risk line is "{money} ({pct}) → {lots} lots" over "{R} planned · {limit} · within limits" ("{money} at risk → {lots} lots · {R} planned" with no setup), from the app's calc copy with the stored instruments and FX rates. Screenshot labels are "{timeframe} · {moment}", e.g. "M15 · Entry".
- **Not in M3 (M4):** creating folders, the daily review screen, Analytics, Playbook, Compare, Reports, Search, CSV import and broker sources in Accounts. More lists only screens that exist.

## 10. Code generation

- The API emits `openapi/openapi.json` from @nestjs/swagger (a script, run in CI too).
- The Kotlin client is regenerated from it with openapi-generator (`pnpm clients`, §8).
- CI fails if `openapi.json` or the generated client differs from what the code produces (the API workflow, which installs Java for the generator).

## 11. Deployment (Coolify)

- Everything runs on the owner's Coolify server, changed through the Coolify API.
- **Resources:**
  - `api`: the Nest app, built from `apps/api/Dockerfile`, served at `https://journal.wisdomose.com` by Coolify's proxy.
  - Postgres and Redis as Coolify database resources.
- **DNS:** `journal.wisdomose.com` must point at the server.
- **Watch paths:** the API app builds only when `apps/api/**`, `spec/**` or the root workspace files change.
- **Backups:** Coolify's scheduled Postgres backups, kept 14 days, sent to an R2 backup bucket.
- **R2:** presigned URLs only work on R2's S3 endpoint, not on custom domains. No CORS rule is needed while the phone is the only client.
- **Android builds:** on GitHub Actions, not on the server.

**Secrets (environment variables):**

- `DATABASE_URL`, `REDIS_URL`
- `BETTER_AUTH_SECRET`, `BETTER_AUTH_URL`
- `RESEND_API_KEY`
- `R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_BUCKET` (and optional `R2_ENDPOINT`, for tests)
- `ANDROID_APK_CERT_SHA256` (for `assetlinks.json` and the passkey origin)

## 12. CI (GitHub Actions)

- **API:** typecheck, lint, tests (including `spec/calc-cases`), build.
- **Android:** unit tests (including `spec/calc-cases`) and a release APK.
- **Android end to end** (`android-e2e.yml`; pushes to `main`, pull requests touching `apps/**`): Postgres, Redis and s3mock as services, the API built and started from source with `NODE_ENV=test`, and the instrumented Compose tests on an emulator against the `e2e` build type (the debug build with `BASE_URL` `http://10.0.2.2:3000`; plain HTTP is allowed only there, only to that host). `NODE_ENV=test` keeps emails in a test mailbox and serves the latest code at `GET /api/v1/test/mailbox/latest?to=` (left out of OpenAPI); in production neither exists, and an API test proves it. Unit tests run on the build type `-PtestBuildType` names (debug unless the end-to-end run passes `e2e`), as AGP 9 runs them only for that one.
- **Code generation:** a drift check for `openapi.json` and the Kotlin client.
- **Images:** on pushes to `main`, CI also publishes `ghcr.io/wisdomose/journal-buddy-api:latest` and `:<sha>`. Coolify can deploy that image or build `apps/api/Dockerfile` itself.
- **APK:** CI signs the release APK with the release key from repository secrets (debug key without them), prints its certificate SHA-256, and uploads it unzipped as `journal-buddy.apk` for 14 days.

## 13. Milestones

Each milestone ends with something the owner can try.

| # | Scope | Done when |
|---|---|---|
| M0 | Monorepo skeleton, API on Coolify (dev), Postgres + Redis, Better Auth in Nest on Fastify, Android skeleton with sign-in, **passkey spike** | Owner creates an account and signs in on the phone; `/me` returns the user; spike result reported |
| M1 | Calculation module + `spec/calc-cases` + Android preview copy, both suites green; schema + migrations; instruments seed; FX job | Every formula in §5 covered, including JPY pairs, XAUUSD, shorts, partial exits, DST session days |
| M2 | Trades API (PUT idempotent, filters), accounts + transactions, setups/rules/variants with risk limits, tags, settings, screenshots via R2, OpenAPI + Kotlin client | Kotlin client generates; drift check passes |
| M3 | Android: all sign-in and account flows (codes, links, passkeys, delete account), Dashboard, Trades, Log trade, Trade detail, Accounts, Settings, **offline queue** | Log a trade in airplane mode; it syncs when back online with server-final numbers |
| M4 | Android: Calendar, Daily review, Analytics, Playbook + setup + variants, Compare, folders, Search, Reports (CSV + PDF), CSV import | Every `Mobile — …` and `Sheet — …` frame implemented |
| M5 | Production on Coolify, backups, CI complete | Live at journal.wisdomose.com |
| Later | Broker sync (Bybit, Binance, cTrader, MT4/MT5) | — |

## 14. Known risks

**Risks:**

- **Native Android passkeys against Better Auth** have no documentation. The M0 spike proved the API side (§4); a real phone run is still needed.
- **Better Auth in Nest on Fastify:** settled at M0, the Nest integration supports it (§4).
- **Two copies of the preview formulas.** Kept honest only by `spec/calc-cases` and CI.
- **Instrument specs differ by broker** (for example index contract sizes). Seed values must be checked by the owner, and the user can edit them.
- **Frankfurter publishes reference rates** once or a few times a day, not live quotes. That is fine for sizing and journaling, but it isn't for live P&L.

## 15. Design changes still to come

The current designs predate some decisions. Until these land, this plan wins:

1. **Edit limit sheet:** risk per trade can be a percentage **or** a fixed amount.
2. **Session times sheet:** read-only. Shows today's built-in session hours converted to the user's zone, with a note that they follow each market's own clock changes. No editing, no "Add a session".
3. **Accounts:** a way to record deposits and withdrawals, see an account's history of them, and edit the starting balance. Equity shown per account.
4. **Email-link browser fallback page:** "Open this on your phone with Journal Buddy installed", plus the code to type in.
5. **Log trade with "No setup":** the risk line becomes a risk field (percentage or fixed amount, like Change risk), empty until filled in, with Save disabled until then. No rules checklist and no "within limits" text.
6. **Placeholder data:** the selected time zone should read Africa/Lagos.
