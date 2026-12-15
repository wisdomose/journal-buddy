# Journal Buddy: build plan

Status: agreed with the owner on 15 Dec 2026. No code has been written yet.
This document is the source of truth for the build agent. Where it is silent, follow the conventions of
the surrounding code and keep things simple. Do not change any decision listed under "Decisions"
without asking the owner.

## 1. What we are building

Journal Buddy is a personal trading journal for forex/CFD and crypto/futures trading. It has three clients:

| Client | Tech | Notes |
|---|---|---|
| Desktop web + mobile web | TanStack Start (React) | One responsive app. Mobile web uses a top bar, a menu drawer and a floating "Log trade" button |
| Android app | Kotlin, fully native | Built first. iOS is out of scope for now |
| API | Rust | The only owner of journal data and the final authority on all calculations |

The designs are in `design/trading-journal.pen`, which opens in Lemon. The canvas is split into five labelled sections, top to bottom. Prototype links connect the screens, menus and sheets (preview with Ctrl+Enter).

- **Desktop screens:** `Journal — Sign in`, `Dashboard`, `Trade log`, `Trade detail`, `Folder: London session`, `Analytics`, `Calendar`, `Daily review`, `Playbook`, `Compare`, `Edit setup`, `Reports`, `Settings`
- **Desktop overlays & menus:**
  - `Overlay — Log trade` (default state) and four expanded states: `… · rules open`, `… · notes open`, `… · mood open`, `… · fees open`
  - `Overlay — Search`
  - Dropdowns: `Popover — Account switcher`, `Filter: Pair`, `Change risk`, `Setup & variant`, `Pick pair`, `Filter: Setup`, `Filter: Session`, `Filter: Result`, `Date range`, `Screenshot tag`, `Trade actions`, `Add to compare`
  - `Dialog — Create folder`, `Import CSV`, `New report`, `Connect account`, `New variant`
- **Android app (`Mobile — …`):** Sign in, Dashboard, Trades, Log trade, Trade detail, Calendar, Daily review, Search, More, Analytics, Playbook, Setup: London breakout, Compare, Reports, Settings, Accounts, Folder: London session
- **Phone option sheets (`Sheet — …`, shared by Android and mobile web):** Pick pair, Account, Setup & variant, Change risk, Filter trades, Date range, Screenshot tag, Edit limit, Trade actions, Add to compare, Time zone, Show results in, Session times
- **Mobile web (`Web mobile — …`):** the same screens as Android in a browser frame, with the menu drawer (`Menu open`) instead of the tab bar and More screen. The Android Accounts screen is replaced by the account switcher in the top bar

Ignore the `Mood board` frame. It holds rejected explorations.

All data in the designs is placeholder.

### Design system (from the .pen variables)

- **Font:** Geist.
- **Neutrals:** canvas `#E6E6E6`, app `#FFFFFF`, rail `#F5F5F5`, tint `#F4F4F4`, tint2 `#EDEDED`, border `#E4E4E4`.
- **Text:** `#111111`, sub `#5F5F5F`, dim `#6B6B6B`.
- **Primary:** black `#0E0E0E` with white text.
- **Results:** gain `#15803D`, loss `#B42318`.
- **Shapes and pattern:** radius 8 for controls and 12 for panels; light neutral panels with 1px borders.
- **Brand:** the wordmark "Journal Buddy" in Geist 600. There is no logo icon, so don't add one.

### UX rules the owner asked for

- **Log trade has two levels.**
  - First level: pair, direction, entry, stop, target, setup, and a single risk line ("Risking 0.5% ($192) → 1.20 lots · 2.6R").
  - Everything else sits in collapsed rows: rules checklist, screenshots & notes, state of mind, fees/time/session.
- **Playbook variants.** A setup can have variants (A · Base, B, C…), each changing a rule or two. Log trade picks setup and variant together. Playbook shows a per-variant results table, and testing variants show a sample-size goal ("6 of 20 trades").
- **Compare.** Compare 2–4 setups or variants side by side: an equity-in-R line per item by trade number, a metrics table with the best value marked, plain findings, and the rules that differ. Frames: `Journal — Compare`, `Dialog — New variant`, `Popover — Setup & variant`.
- **Multiple screenshots per trade.** Each has a timeframe tag (H4, M15, M1 exit…) and can be reordered and removed. Paste, drop and pick-several all work.
- **No AI-flavoured or generic visuals.** Follow the design file.

## 2. Decisions

| Area | Decision |
|---|---|
| Repo | One GitHub monorepo. CI on GitHub Actions |
| Backend | Rust: Axum on Tokio |
| Database | Postgres. SQLx with compile-time-checked queries and `sqlx migrate` migrations. Journal tables in schema `journal` |
| Money and prices | `numeric` in Postgres, `rust_decimal` in Rust. Never floats |
| Cache and jobs | Redis. Background jobs with `apalis` (Redis-backed) |
| Web | TanStack Start, TanStack Query, Tailwind. Charts: lightweight-charts (candles), Recharts (stats) |
| Android | Kotlin + Jetpack Compose. Room for local storage, WorkManager for the offline sync queue |
| Auth | Better Auth (official, TypeScript), mounted inside the TanStack Start app. Plugins: email+password, passkey, bearer, JWT, plus `tanstackStartCookies` last. Auth tables in schema `auth`. The Rust API verifies Better Auth JWTs against the JWKS. It never reads auth tables |
| Sign-in methods | Email + password, and passkeys. Password reset by email |
| Email | Resend (sending domain `wisdomose.com`, which must be verified in Resend) |
| Screenshots | Cloudflare R2 through presigned PUT and GET URLs |
| FX rates | Frankfurter (`https://api.frankfurter.dev/v2/rates`), fetched by a daily job. No API key |
| Calculations | Shared Rust crate `journal-core`. Clients compute previews locally (WASM on web, UniFFI on Android). The API recomputes on save, and its stored values are final |
| Offline | The Android app has a full offline queue for creating and editing trades and uploading screenshots |
| Brokers | Not built in v1. The data model and UI keep a place for them. v1 has manual entry and CSV import |
| Hosting | The owner's VPS with Docker Compose: Caddy, web, api, worker, Postgres, Redis |
| Domain | `journal.wisdomose.com` |

### Versions checked on 15 Dec 2026 (use the current release of the same major line)

- **Rust crates:** axum 0.8.9, tokio 1.54, sqlx 0.9.1, rust_decimal 1.43, apalis 1.4.0, redis 1.8.5, utoipa 6.0.0, uniffi 0.33.0, wasm-bindgen 0.2.130, jsonwebtoken 12.0.0 (supports EdDSA and JWK sets), aws-sdk-s3 1.166, uuid 1.29.
- **Rust tools:** wasm-pack 0.15.1, cargo-ndk 4.1.2.
- **npm packages:** @tanstack/react-start 1.170.1, @tanstack/react-query 5.108.7, @hey-api/openapi-ts 0.99.0, @openapitools/openapi-generator-cli 2.44.1, lightweight-charts 5.4.0.

## 3. Repository layout

```
journal/
  apps/
    web/            TanStack Start app + Better Auth (TypeScript)
    api/            Rust Axum API (binary: api)
    worker/         Rust apalis worker (binary: worker), or a second binary in apps/api
    android/        Gradle project (Kotlin, Compose)
  crates/
    journal-core/   pure calculations, no IO; exposes Rust API + wasm-bindgen + UniFFI bindings
    journal-db/     SQLx queries and models shared by api and worker (optional split)
  packages/
    api-client/     generated TypeScript client (@hey-api/openapi-ts) — generated, committed
    core-wasm/      wasm-pack output of journal-core for the web — generated
  openapi/
    openapi.json    emitted by the API (utoipa) — committed; source for TS and Kotlin clients
  deploy/
    docker-compose.yml, Caddyfile, backup script
  design/
    trading-journal.pen
  docs/
    PLAN.md
  justfile          cross-language tasks (see §10)
  Cargo.toml        Cargo workspace
  pnpm-workspace.yaml
```

## 4. Auth flow

- **Better Auth** lives at `apps/web/src/routes/api/auth/$.ts`, the official TanStack Start integration.
  - **Base URL:** `https://journal.wisdomose.com`.
  - **Passkeys:** `rpID = journal.wisdomose.com`, `rpName = Journal Buddy`.
  - **Allowed origins:** the web origin plus the Android app's origin (see the passkey spike).
- **JWT plugin:** EdDSA (Ed25519, the default) and a 15-minute expiry. Keep the defaults for issuer and audience, which both equal the base URL. The subject is the user id.
  - JWKS is served at `/api/auth/jwks`.
- **Web:**
  - The browser has a Better Auth cookie session.
  - To call the Rust API, the web client gets a JWT from `/api/auth/token` (`authClient.token()`), caches it until shortly before it expires, and sends `Authorization: Bearer <jwt>`.
  - Route protection uses `beforeLoad` with a pathless `_protected` layout, as in the Better Auth TanStack Start docs.
- **Android:**
  - Sign-in calls the Better Auth endpoints directly (`/api/auth/sign-in/email`; passkey sign-in, see the spike).
  - Read the session token from the `set-auth-token` response header (bearer plugin) and store it in encrypted storage.
  - Exchange it for a JWT at `/api/auth/token` using `Authorization: Bearer <session token>`, then call the Rust API with the JWT.
  - On a 401 from the API, refresh the JWT once, then send the user to sign-in.
- **Rust API:**
  - Middleware fetches the JWKS at startup and caches it. It refetches when it sees an unknown `kid`, and refreshes hourly.
  - It verifies the signature, `exp`, `iss` and `aud` with `jsonwebtoken`, then puts `user_id` (`sub`) into the request context.
  - No database lookup for auth.
- **Password reset:** Better Auth's `sendResetPassword` sends the email through Resend.
- **Passkey spike (do this first in M0).** Prove that a native Android app can register and sign in with passkeys against Better Auth's passkey plugin.
  - Use Android Credential Manager, with a Digital Asset Links file at `https://journal.wisdomose.com/.well-known/assetlinks.json` served by the web app.
  - Better Auth's docs only cover Expo, not native Android. Two things need confirming:
    1. Which origin the plugin receives from Android (the APK signing-key hash origin) and how to allow it.
    2. Which plugin endpoints return registration and authentication options for a non-browser client.
  - If it can't be made to work cleanly, Android ships with email+password only and the owner is told. Don't fall back silently.
  - Android `minSdk 28` is assumed because Credential Manager passkeys need Android 9 or later. Confirm this in the spike.

## 5. Calculations (`crates/journal-core`)

This crate is pure, with no IO. All money values are `Decimal`. It exposes three ways in:

1. A plain Rust API, used by the API and the worker.
2. `wasm-bindgen` exports, built with wasm-pack into `packages/core-wasm` for the web.
3. UniFFI bindings for Kotlin, built with cargo-ndk for the Android ABIs.

Definitions (dir = +1 long, −1 short):

- `stop_distance = |entry − stop|`
- `planned_r = dir × (target − entry) / stop_distance`
- `realized_r = dir × (exit − entry) / stop_distance`. With partial exits, `exit` is the size-weighted average exit price. R ignores fees.
- `risk_amount_account_ccy = stop_distance × size × contract_size × rate(quote → account_ccy)`
- **Position sizing:** given `risk_pct` and account equity, `size = (equity × risk_pct) / (stop_distance × contract_size × rate)`, rounded down to the instrument's `size_step`.
- `pips = price_move / pip_size`, as shown next to stop and target in the form.
- `gross_pnl = dir × (exit − entry) × size × contract_size × rate`
- `net_pnl = gross_pnl − commission + swap_or_funding`. For imported trades, the broker's own P&L wins if it is present.
- **Session tagging:** based on the entry time, converted to the user's timezone (default `Europe/London`), using the user's configurable session windows. Defaults are Asia 00:00–07:00, London 07:00–12:00, Overlap 12:00–13:00, New York 13:00–17:00. Handle DST correctly.
- **Rule breaches for a trade** are any of:
  - an unchecked setup rule;
  - risk % above the limit;
  - a trade taken after the daily loss stop was hit;
  - a trade beyond max trades per day;
  - a trade within the cool-off after a loss.

  Limits belong to the trade's setup (risk limits are per playbook setup, not account-wide). The variant's override wins where it sets one. Daily loss stop, max trades per day and cool-off count only that setup's trades in the same account on the same trading day (user's timezone). Trades with no setup have no limits to break.
- **Rates:** use the latest Frankfurter rate on or before the trade date, and store the rate on the trade so results never change later. If the quote currency equals the account currency, the rate is 1. Treat USDT as USD.

The API recomputes every derived field on create and update. Client values are previews only and are never trusted.

Instrument specs (`pip_size`, `contract_size`, `size_step`, `price_precision`, base and quote currency) come from a seeded `instruments` table that the user can edit. Seed at least EURUSD, GBPUSD, USDJPY, GBPJPY, XAUUSD, NAS100, BTCUSDT, ETHUSDT and SOLUSDT, with conventional specs (for example FX contract 100,000 and pip 0.0001, or 0.01 for JPY pairs; XAUUSD contract 100 oz). Mark the seed values as needing the owner's broker check.

## 6. Data model (schema `journal`)

All ids are UUIDv7. For trades and screenshots the client may generate them (offline). Timestamps are `timestamptz` in UTC. Every table has `user_id`, `created_at`, `updated_at`, and a `version int` for optimistic concurrency.

| Table | Key columns |
|---|---|
| `trading_accounts` | name, broker, platform, account_currency, source (`manual`/`csv`/`bybit`/`binance`/`ctrader`/`mt4`/`mt5`), external_account_id, starting_equity, archived |
| `instruments` | symbol, asset_class (`fx`/`metal`/`index`/`crypto`), base_ccy, quote_ccy, pip_size, contract_size, size_step, price_precision (user-scoped overrides allowed) |
| `fx_rates` | date, base, quote, rate (global, written by the daily job) |
| `setups` | name, description, sessions[], instruments[], archived, risk_per_trade_pct, daily_loss_stop_r, max_trades_per_day, cooloff_minutes (risk limits live here, per setup) |
| `setup_rules` | setup_id, kind (`entry`/`skip`), text, position (the Base variant's rules) |
| `setup_variants` | setup_id, key (`A`, `B`, `C`…), name, parent_variant_id, status (`main`/`testing`/`retired`), decide_after_trades (default 20), optional risk-limit overrides (same four columns, null = use the setup's). Every setup has exactly one `main` variant, created with the setup as "A · Base" |
| `variant_rule_changes` | variant_id, setup_rule_id (null for an added rule), action (`replace`/`add`/`remove`), text, position. A variant's effective rules = Base rules with these changes applied |
| `comparisons` | name, items jsonb (2–4 of `{setup_id, variant_id or null for all variants}`), period (saved Compare views) |
| `trades` | account_id, instrument_id, setup_id, variant_id (defaults to the setup's main variant), direction, entry_price, stop_price, target_price, exit_price, size, opened_at, closed_at, status (`open`/`closed`), commission, swap_funding, leverage, fx_rate_used, session, risk_pct, risk_amount, planned_r, realized_r, gross_pnl, net_pnl, notes, source, external_id (unique per account when set), client_updated_at, deleted_at |
| `trade_exits` | trade_id, price, size, at (partial exits) |
| `trade_rule_checks` | trade_id, setup_rule_id, followed bool (snapshot of rule text) |
| `tags` | kind (`mood`/`mistake`), name, position |
| `trade_tags` | trade_id, tag_id |
| `trade_screenshots` | trade_id, object_key, content_type, bytes, width, height, timeframe_label, position, status (`pending`/`ready`) |
| `trade_events` | trade_id, at, kind (`opened`/`stop_moved`/`partial`/`closed`/`note`), data jsonb |
| `daily_reviews` | date, plan_bias, plan_news, plan_limits, went_well, went_wrong, do_differently, sleep, focus, patience (1–5), reviewed_at |
| `folders` | name, filter jsonb (account_ids, sessions, setup_ids, instrument_ids, tag_ids, result), position |
| `user_settings` | timezone, session windows jsonb, display_unit (`r`/`money`/`pips`), base_currency |
| `reports` | name, period_start, period_end, account_ids, include jsonb, snapshot jsonb, auto bool |
| `sync_runs` | account_id, started_at, finished_at, status, imported, skipped, error (for CSV import now, brokers later) |
| `import_jobs` | file object key, mapping jsonb, status, counts |

## 7. API (Rust, `/api/v1`, JSON, OpenAPI via utoipa)

**Conventions**

- Errors use `application/problem+json`, with a stable `code` field.
- List endpoints use cursor pagination.
- Every write accepts `If-Match: <version>`. If the versions don't match, the API returns 409 with the current server copy.

**Endpoints**

- `GET /me`, plus `GET/PUT /settings` (timezone, sessions, display, base currency). Risk limits are edited on the setup (`PATCH /setups/{id}`) and optionally overridden on a variant
- `GET/POST/PATCH /accounts`
- `GET/POST/PATCH /instruments`
- `GET /fx-rates?date=` (clients cache this for offline previews)
- `PUT /trades/{id}`: an idempotent create-or-update with a client-generated id, which the offline queue relies on. Also `GET /trades` with filters (account, instrument, session, setup, result, tag, date range, folder_id, q), `GET /trades/{id}` and `DELETE /trades/{id}` (soft delete)
- `POST /trades/{id}/screenshots/upload-url`: returns a presigned R2 PUT URL. The Content-Type is signed, the size is limited to 10 MB, and the URL expires in 10 minutes.
- `POST /trades/{id}/screenshots/{sid}/confirm`, `PATCH` (timeframe label and position), `DELETE`
  - Screenshot reads return short-lived presigned GET URLs.
- `GET/POST/PATCH/DELETE /setups`, plus `/setups/{id}/rules` (with reorder)
- **Variants:** `GET/POST /setups/{id}/variants`, `PATCH/DELETE /variants/{id}` (rename, rule changes, status), `POST /variants/{id}/promote` (makes it `main`, the old main becomes `testing`). The rules checklist for a trade is the effective rule list of its variant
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
- **Reports:** `GET/POST /reports` and `GET /reports/{id}/export.csv`. For PDF in v1, the web app renders a print-styled report page and the user saves it as PDF from the browser.
- **CSV import:** `POST /imports` (upload URL plus column mapping), `GET /imports/{id}`
- **Health:** `GET /healthz`

**Background jobs (apalis on Redis)**

- Daily FX rates fetch at 22:30 UTC
- Monthly auto-report on the 1st
- Remove screenshot objects still `pending` after 24 hours
- CSV import processing
- Later: broker sync

## 8. Web app

- One responsive app. At desktop widths it uses the sidebar layout. On mobile it uses the top bar, a drawer for the sidebar, a floating "Log trade" button, and Log trade as a full page at `/trades/new`.
- Log trade is a side sheet on desktop. The risk line is computed live with `core-wasm` using cached instruments and FX rates.
- Screenshots support paste (Ctrl+V), drop, and multi-select. Each is uploaded straight to R2 through a presigned URL, then confirmed.
- Server state is handled by TanStack Query using the generated client in `packages/api-client`.

## 9. Android app

- **Screens:** Dashboard, Trades, Log trade (bottom sheet), Trade detail (screenshot pager), Calendar, Daily review, More. Bottom tab bar with a centre "+". Follow the `Mobile — *` frames.
- **Offline queue:**
  - Room holds trades, screenshots (local file path and upload state), instruments, fx_rates, setups, tags and settings.
  - Creates and edits are written locally first with a client UUIDv7 and a `pending` flag.
  - A WorkManager job (network-constrained, with backoff) sends `PUT /trades/{id}` with `If-Match`.
  - Then it uploads pending screenshots (get the upload URL, PUT to R2, confirm).
  - It replaces local derived fields with the server's response.
  - On 409, the server copy wins. Keep the local edit as a dismissible "conflict" note in the trade detail.
  - Lists show a small "not synced" marker on pending trades.
- **Calculations:** previews use the UniFFI build of `journal-core`.
- **Generated API client:** Kotlin, from `openapi/openapi.json` via openapi-generator.

## 10. Code generation and the `justfile`

- `just openapi`: the API binary emits `openapi/openapi.json`.
- `just clients`: regenerates `packages/api-client` (TypeScript) and the Android Kotlin client from `openapi.json`.
- `just core`: builds `packages/core-wasm` (wasm-pack) and the Android `.so` files plus Kotlin bindings (cargo-ndk + uniffi-bindgen).
- `just dev`: Postgres and Redis through Docker Compose, then the API, the worker and the web app.
- CI fails if `openapi.json` or the generated clients differ from what the code produces.

## 11. Deployment (VPS)

**Docker Compose services:**

- `caddy` (automatic TLS for `journal.wisdomose.com`)
- `web` (Node, TanStack Start + Better Auth)
- `api` (Rust)
- `worker` (Rust)
- `postgres`
- `redis`

**Caddy routing on one origin (no CORS):**

- `/api/auth/*` → web
- `/api/v1/*` → api
- `/.well-known/assetlinks.json` → web
- everything else → web

**Other operations:**

- **Backups:** a nightly `pg_dump`, kept for 14 days and copied off the VPS (an R2 backup bucket is fine).
- **R2:** set a CORS rule on the bucket allowing `https://journal.wisdomose.com` for PUT and GET. Presigned URLs only work on R2's S3 endpoint, not on custom domains.

**Secrets (environment variables):**

- `DATABASE_URL`, `REDIS_URL`
- `BETTER_AUTH_SECRET`, `BETTER_AUTH_URL`
- `RESEND_API_KEY`
- `R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_BUCKET`
- `JWT_ISSUER`, `JWT_AUDIENCE`, `JWKS_URL`

## 12. CI (GitHub Actions)

- **Rust:** fmt, clippy, tests (SQLx offline mode with committed `.sqlx`), plus `journal-core` property tests for the calculations.
- **Web:** typecheck, lint, tests, build.
- **Android:** assembleDebug and unit tests.
- **Code generation:** a drift check for `openapi.json` and the generated clients.
- **Images:** Docker images built on main.

## 13. Milestones

Each milestone ends with something the owner can try.

| # | Scope | Done when |
|---|---|---|
| M0 | Monorepo skeleton, Compose for dev, Better Auth in web, JWT verification in Rust, **passkey spike on Android** | Sign up/in on web; Rust `/me` returns the user; spike result reported to owner |
| M1 | `journal-core` with tests; schema + migrations; instruments seed; FX job | Core tests cover every formula in §5, including JPY pairs, XAUUSD, shorts, partial exits |
| M2 | Trades API (PUT idempotent, filters), setups/rules with per-setup risk limits, variants, tags, user settings, screenshots via R2 | OpenAPI emitted; TS + Kotlin clients generate |
| M3 | Web: dashboard, trade log, Log trade (two levels, multi-screenshot), trade detail, settings | Owner can log and review trades on desktop and phone browser |
| M4 | Web: analytics, calendar, daily review, playbook + edit setup + variants, compare, folders, search, reports (CSV + print PDF), CSV import | All desktop and mobile-web frames implemented |
| M5 | Android: auth, offline queue, all `Mobile — *` screens | Log a trade in airplane mode; it syncs when back online with server-final numbers |
| M6 | Deploy to VPS, backups, CI complete | Live at journal.wisdomose.com |
| Later | Broker sync (Bybit, Binance, cTrader, MT4/MT5), iOS | — |

## 14. Known risks

- **Native Android passkeys against Better Auth** have no documentation. The M0 spike covers this.
- **Instrument specs differ by broker** (for example index contract sizes). Seed values must be checked by the owner, and the user can edit them.
- **Frankfurter publishes reference rates** once or a few times a day, not live quotes. That is fine for sizing and journaling, but it isn't for live P&L.
- **The rule-breach logic needs the owner's confirmation** on edge cases. For example: does a breakeven trade after the daily stop count as a breach? Ask the owner when this comes up.
