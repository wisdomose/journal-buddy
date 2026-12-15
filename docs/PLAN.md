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

**Not in v1:** a website (desktop or mobile web) and iOS. The desktop and mobile-web frames stay in the design
file for later and are not built now.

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

**Kept for later, not built in v1:** every `Journal — …`, `Overlay — …`, `Popover — …`, `Dialog — …` and
`Web mobile — …` frame.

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
  - First level: pair, direction, entry, stop, target, setup, and a single risk line ("Risking 0.5% ($192) → 1.20 lots · 2.6R").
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
- **Account deletion:** in the app only, `Mobile — Delete account · Confirm` (type DELETE). Deletes the user, their trades, screenshots (including the R2 objects), setups and reviews. There is no web deletion page: the owner is the only user and the app is not on Google Play. If it is ever published there, Play requires a web page for deletion requests too (https://support.google.com/googleplay/android-developer/answer/13327111).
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
| `trades` | account_id, instrument_id, setup_id, variant_id (defaults to the setup's main variant), direction, entry_price, stop_price (now), stop_price_initial (the first stop set; R is measured against it), target_price, exit_price, size, opened_at, closed_at, status (`open`/`closed`), commission, swap_funding, leverage, fx_rate_used, session, risk_mode, risk_value, risk_amount, planned_r, realized_r, gross_pnl, net_pnl, broker_pnl (imports), notes, source, external_id (unique per account when set), client_updated_at, deleted_at |
| `trade_exits` | trade_id, price, size, at (partial exits) |
| `trade_rule_checks` | trade_id, then exactly one of setup_rule_id (a Base rule as it is) or variant_rule_change_id (a rule the variant added or replaced): the **effective** rule checked. rule_kind and rule_text are snapshots; followed bool |
| `tags` | kind (`mood`/`mistake`), name, position |
| `trade_tags` | trade_id, tag_id |
| `trade_screenshots` | trade_id, object_key, content_type, bytes, width, height, timeframe_label, position, status (`pending`/`ready`) |
| `trade_events` | trade_id, at, kind (`opened`/`stop_moved`/`partial`/`closed`/`note`), data jsonb |
| `daily_reviews` | date, plan_bias, plan_news, plan_limits, went_well, went_wrong, do_differently, sleep, focus, patience (1–5), reviewed_at |
| `folders` | name, filter jsonb (account_ids, sessions, setup_ids, instrument_ids, tag_ids, result), position |
| `user_settings` | keyed by user_id: timezone (IANA name, default `Africa/Lagos`), display_unit (`r`/`money`/`pips`), base_currency |
| `reports` | name, period_start, period_end, account_ids, include jsonb, snapshot jsonb, auto bool |
| `sync_runs` | account_id, started_at, finished_at, status, imported, skipped, error (for CSV import now, brokers later) |
| `import_jobs` | account_id, file object key, mapping jsonb, status, counts |

Session hours are not stored: they are built into the calculation module (§5).

**Settled at M1** (`apps/api/src/db/schema/journal.ts`, migrations in `apps/api/drizzle/`):

- Enums are Postgres enums in schema `journal`; the ones the calculation module also uses (direction, risk mode, rule kind, change action, session) take their values from it.
- Column sizes: prices `numeric(24,10)`, sizes `numeric(24,8)`, money `numeric(20,2)` (stored rounded), commission and swap `numeric(20,8)` (as entered or imported), rates `numeric(30,16)`, R `numeric(12,2)`.
- Trades, rules, variants and setups referenced by trades can't be hard-deleted (foreign keys without cascade): archive the setup instead. Deleting the user removes everything of theirs.
- Full-text search: `trades.search` (notes) and `daily_reviews.search` (all six text fields) are generated English `tsvector` columns with GIN indexes.
- The instruments seed is migration `0002_instruments_seed.sql`: 19 global rows with fixed ids, all `needs_broker_check`.

## 7. API (NestJS on Fastify, `/api/v1`, JSON, OpenAPI via @nestjs/swagger)

**Conventions**

- Errors use `application/problem+json`, with a stable `code` field.
- List endpoints use cursor pagination.
- Every update accepts `If-Match: <version>`. If the versions don't match, the API returns 409 with the current server copy.
- Request validation with class-validator DTOs, which also feed the OpenAPI document.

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
- **CSV import:** `POST /imports` (upload URL plus column mapping), `GET /imports/{id}`
- **Health:** `GET /healthz`

**Outside `/api/v1`:** `/api/auth/*` (Better Auth), `/.well-known/assetlinks.json`, `/auth/verify` and `/auth/reset` (browser fallback pages for email links).

**Background jobs (BullMQ on Redis)**

- Daily FX rates fetch at 22:30 UTC (built at M1): a BullMQ job scheduler on queue `fx-rates`. It asks Frankfurter's `/v2/rates?base=EUR&quotes=…&from=…&to=…` for every currency an instrument quotes in, an account or setting uses, plus USD, GBP, JPY, CHF, CAD, AUD and NZD (USDT counts as USD; codes Frankfurter doesn't know are skipped). Planned per currency: a currency with no row on or before 30 days ago (the first run, or a currency newly needed by an account, setting or instrument) is fetched from 30 days ago; the rest are re-fetched from 3 days before their own latest stored date (at most a year back), because blended rates can still shift. Currencies with the same range share one request. Rows are upserted, so a run can repeat safely. Five tries, 1, 2, 4 and 8 minutes apart.
  - `FxRatesService.ensureRates(currencies, fromDate)` fetches on demand what is missing before a currency's first stored row (all of it, up to today, for a currency with none), a year per request: for CSV imports of old trades (M2). `chooseStoredRate(from, to, on)` is the server's rate for a trade, `chooseRate` over the stored rows.
- Monthly auto-report on the 1st
- Remove screenshot objects still `pending` after 24 hours
- CSV import processing
- Account deletion (from the app): remove rows and R2 objects
- Later: broker sync

## 8. Android app

- **Screens:** follow the `Mobile — …` and `Sheet — …` frames. Bottom tab bar (Home, Trades, Calendar, More) with Log trade as a bottom sheet. Analytics, Playbook, Compare, Reports, Settings, Accounts, Search and folders are reached from More.
- **Sign-in and account:** every `Mobile — …` sign-in and account frame (§1, §4). The app handles the App Links for verification and reset.
- **Accounts:** each account shows its equity, and lets the user record deposits and withdrawals and edit the starting balance (design to come, §15).
- **Reports as PDF:** the report screen is laid out for printing and saved through Android's print framework (`PrintManager`, "Save as PDF"). No server-side PDF.
- **Calculations:** previews use the app's copy of the preview formulas (§5).
- **Generated API client:** Kotlin, from `openapi/openapi.json` via openapi-generator.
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

## 10. Code generation

- The API emits `openapi/openapi.json` from @nestjs/swagger (a script, run in CI too).
- The Kotlin client is regenerated from it with openapi-generator.
- CI fails if `openapi.json` or the generated client differs from what the code produces.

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
- `R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_BUCKET`
- `ANDROID_APK_CERT_SHA256` (for `assetlinks.json` and the passkey origin)

## 12. CI (GitHub Actions)

- **API:** typecheck, lint, tests (including `spec/calc-cases`), build.
- **Android:** unit tests (including `spec/calc-cases`) and a release APK.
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
| Later | Website (the `Journal — …` and `Web mobile — …` frames), broker sync (Bybit, Binance, cTrader, MT4/MT5), iOS | — |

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
