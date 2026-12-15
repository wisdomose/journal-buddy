# Journal Buddy

A personal trading journal for forex/CFD and crypto/futures. Log trades quickly, attach chart screenshots,
check rule discipline, and review performance in R.

> Status: planning complete, no code yet. Build and design agents start with [`docs/PLAN.md`](docs/PLAN.md),
> which holds every agreed decision, the data model, the API outline, the calculation definitions, the open
> questions and the milestones.

## What v1 is

- **Android app:** native Kotlin + Jetpack Compose, with offline reading and adding. It is the only client in v1.
- **API:** NestJS on Fastify (TypeScript), with sign-in built in.
- **Not in v1:** a website and iOS. Their designs stay in the design file for later.

## Stack at a glance

| Layer | Choice |
|---|---|
| API | NestJS on `@nestjs/platform-fastify`, Drizzle ORM, decimal.js, @nestjs/swagger (OpenAPI) |
| Auth | Better Auth inside the API: email + password, passkeys, codes and links for verification and reset. The app uses a bearer session token |
| Jobs | BullMQ on Redis (FX rates, cleanup, imports, reports, account deletion) |
| Data | Postgres (`journal` and `auth` schemas), Redis |
| Android | Kotlin, Compose, Room, WorkManager, Credential Manager, Kotlin client generated from `openapi.json` |
| Calculations | Final on the API. Android keeps a small copy for offline previews. Both are tested against the same cases in `spec/calc-cases` |
| Files | Cloudflare R2 (presigned uploads) |
| Email | Resend |
| FX rates | Frankfurter, fetched daily |
| Hosting | Coolify on the owner's server, at `journal.wisdomose.com` |
| CI | GitHub Actions (Android builds run there too) |

## Repository layout

```
apps/api          NestJS (Fastify) API, Better Auth, BullMQ workers
apps/android      Android app
spec/calc-cases   shared calculation test cases, read by both test suites
openapi/          openapi.json (source for the Kotlin client)
design/           trading-journal.pen (open in Lemon)
docs/PLAN.md      the build plan
```

## Development (once M0 is built)

Requirements: Node LTS and pnpm, Docker (Postgres and Redis for local work), Android Studio (JDK 17+).

Copy `.env.example` to `.env` and fill in the secrets listed in `docs/PLAN.md` §11.

## Design

All screens are in `design/trading-journal.pen`. The Android app is the `Mobile — …` and `Sheet — …` frames,
plus the sign-in and account frames and the two emails. Frame names and the design changes still to come are
in `docs/PLAN.md` §1 and §15. The data in the designs is placeholder.
