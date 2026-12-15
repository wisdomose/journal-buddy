# Journal Buddy

A personal trading journal for forex/CFD and crypto/futures. Log trades quickly, attach chart screenshots,
check rule discipline, and review performance in R.

> Status: planning complete, no code yet. Build agents start with [`docs/PLAN.md`](docs/PLAN.md), which holds
> every agreed decision, the data model, the API outline, the calculation definitions and the milestones.

## Clients

- **Web** (desktop and mobile web): TanStack Start
- **Android**: native Kotlin + Jetpack Compose, with an offline queue
- **API**: Rust (Axum)

## Stack at a glance

| Layer | Choice |
|---|---|
| API | Rust, Axum, SQLx, rust_decimal, utoipa (OpenAPI) |
| Jobs | apalis on Redis (FX rates, cleanup, imports, reports) |
| Data | Postgres (`journal` and `auth` schemas), Redis |
| Shared maths | `crates/journal-core`, compiled to WASM for the web and through UniFFI for Android. The API is final |
| Web | TanStack Start, TanStack Query, Tailwind, lightweight-charts, Recharts |
| Auth | Better Auth in the web app (email+password, passkeys). The Rust API verifies its JWTs through JWKS |
| Files | Cloudflare R2 (presigned uploads) |
| Email | Resend |
| FX rates | Frankfurter, fetched daily |
| Hosting | Docker Compose on a VPS behind Caddy, at `journal.wisdomose.com` |
| CI | GitHub Actions |

## Repository layout

```
apps/web        TanStack Start + Better Auth
apps/api        Rust API
apps/worker     Rust background worker
apps/android    Android app
crates/         journal-core (calculations), journal-db
packages/       generated TS API client, core-wasm build
openapi/        openapi.json (source for generated clients)
deploy/         docker-compose.yml, Caddyfile, backups
design/         trading-journal.pen (open in Lemon)
docs/PLAN.md    the build plan
```

## Development (once M0 is built)

Requirements:

- Rust stable, with the `wasm32-unknown-unknown` and Android targets
- wasm-pack, cargo-ndk
- Node LTS and pnpm
- Android Studio (JDK 17+)
- Docker
- just

```
just dev        # Postgres + Redis in Docker, then api, worker and web
just openapi    # regenerate openapi/openapi.json from the API
just clients    # regenerate the TypeScript and Kotlin API clients
just core       # build journal-core for web (WASM) and Android (.so + Kotlin bindings)
```

Copy `.env.example` to `.env` and fill in the secrets listed in `docs/PLAN.md` §11.

## Design

All screens are in `design/trading-journal.pen`: desktop, Log trade states, dialogs, the Android app and mobile web.
Frame names are listed in `docs/PLAN.md` §1. The data in the designs is placeholder.
