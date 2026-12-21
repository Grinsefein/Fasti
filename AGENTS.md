# Fasti (ChronoSelf) Agent Guide

Fasti is an independent repository: do not merge it into a monorepo or move code into Horrea/Instrumenta. Shared backend files under `server/src/shared/` are vendored byte-identically; see the workspace `AGENTS.md` and `server/README.md`.

## Backend layout (`server/`)

- `src/main.ts` — process entrypoint (`node src/main.ts`).
- `src/app.ts` — `createApp(opts)` factory wiring middleware, shared auth/health routers and controllers.
- `src/config.ts`, `src/constants.ts` — env parsing via shared `parseBaseEnv`, app defaults.
- `src/db/{database,migrations}.ts` — shared `SqliteDatabase` wrapper, schema + additive migrations for legacy Fasti DBs.
- `src/services/` — `auth.ts` (shared `AuthService` hooks: `secondary_tzid`, `working_hours_json`, default Personal/Work/Tasks calendars), `calendar.service.ts`, `calendar-data.service.ts`.
- `src/controllers/` — `calendar`, `sharing`, `rsvp` controllers (HTTP layer only).
- `src/utils/` — `time.ts`, `layout.ts`, `ics.ts` (pure calendar/ICS helpers, exported names preserved for fixtures).
- `src/shared/` — vendored shared contract layer (never edit only one repo's copy).
- `test/` — TypeScript node:test suites (`blueprint.test.ts`, `auth.test.ts`, `contract.test.ts`).

## Conventions and compatibility

- Node ≥ 24 native TS stripping: explicit `.ts` imports, erasable syntax only, `npm run typecheck` passes.
- Canonical auth is mounted at `/api/v1/auth/*` (shared router). Legacy Fasti JWT tokens `{id,email,name}` are accepted via the shared verifier fallback; new tokens are canonical HS256 with `iss`/`aud = lateinlabs`.
- Preserve existing `/api/calendar/*`, `/rsvp/*`, `/public/*`, `/api/v1/sync`, `/api/v1/feeds`, `/api/v1/calendars/*`, `/api/v1/export/all.ics`, `/api/v1/import/ics`, `/api/v1/events/purge` paths and response shapes. Register still creates default calendars; login/profile include `secondaryTzid` and `workingHours`.
- Registration minimum password length is 8 characters (shared contract).
- Health at `/api/v1/health` and `/api/health` keeps legacy fields `status`, `service: chronoself-server`, `version`, `schema`, `allowRegistration`, `serverTime` alongside canonical fields.
- Run: `cd server && npm install && npm run typecheck && npm test`.
- Android sources under `app/` use the legacy client API; keep compatibility when changing server behavior.
