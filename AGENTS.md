# Working in this repo

`docs/PLAN.md` is the source of truth. Designs are in `design/trading-journal.pen` (JSON; read it with
`python3 -I` scripts, never edit it). Where a design and the plan disagree, the plan wins.

## Text in the product

Every string a user sees is the bare minimum that says what something is or what to do. No sentences that
explain what a button will do next, why something is needed, or what happens afterwards. Errors say what went
wrong in a few words. When a design frame has longer copy than that, shorten it.

## Android

- Every piece of text uses Geist through the Compose theme.
- Strings live in `res/values/strings.xml`.
- Motion comes only from `ui/theme/Motion.kt` and `ui/navigation/NavMotion.kt`.
- Any enum or class looked up by name at runtime (navigation route arguments, anything reflected) carries
  `@Keep`. The release build is minified; a debug build passing proves nothing about it.
- Build locally only with a capped heap: `./gradlew --no-daemon --max-workers=2` and
  `org.gradle.jvmargs=-Xmx1536m`, `ANDROID_HOME=/home/wisdom/android-sdk`. Check `df -h /` first. Run
  `./gradlew --stop` and delete build outputs afterwards. There is no emulator on this server; CI has one.

## API

- NestJS on Fastify, Drizzle, Better Auth, BullMQ. Money is `numeric` in Postgres and `decimal.js` in code,
  never floats.
- Ids are UUIDv7 from the `uuid` package, never `crypto.randomUUID`.
- Every endpoint is in the OpenAPI document; regenerate `openapi/openapi.json` after API changes.
- Tests may use throwaway Postgres and Redis containers named `jb-test-*` with small memory limits. Stop and
  remove them when done. The server is short on RAM.

## Shared calculations

The API's `apps/api/src/calc/` is final. Android keeps a copy of the preview formulas only. Both test suites
read the same cases from `spec/calc-cases/`. Changing a formula means changing both copies and adding a case.

## Process

- Builders never commit or push; the orchestrator does after review.
- Use the conventional library for each job. If the plan turns out wrong or impossible, do the closest correct
  thing and say so in the report.
- Stop every process and container you start, by its own process or container id. Never `pkill -f` or
  kill by name pattern: the deployed API and other projects run on this same server.
- Reports are numbered lists in plain language: what was built, what was run and its results, what was not
  verified.
