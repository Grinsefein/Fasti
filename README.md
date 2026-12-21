# Fasti — ChronoSelf Calendar

Fasti is the ChronoSelf calendar project: a Kotlin/Jetpack Compose Android client plus a self-hosted TypeScript calendar server/PWA.

**Repository independence:** Fasti is its own git repository. It is not part of a monorepo and must not be merged with Horrea or Instrumenta. Shared backend auth/contract files are vendored byte-identically under `server/src/shared/` (see `AGENTS.md` and `server/README.md`).

## Server quick start

Requires **Node.js ≥ 24** (native TypeScript type stripping; no build step).

```bash
cd server
npm install
npm run typecheck
npm test
npm start            # listens on PORT (default 8080)
```

Or use Docker Compose:

```bash
cd server
cp .env.example .env   # set JWT_SECRET
docker compose up -d --build
```

Key endpoints: `GET /api/v1/health`, `POST /api/v1/auth/register`, `POST /api/v1/auth/login`, `GET /api/v1/auth/me`, `GET /api/v1/auth/status`, `POST /api/v1/auth/logout`, plus the legacy `/api/calendar/*` API and public `/public/:slug` pages.

See `server/README.md` for configuration, endpoints and the shared backend contract.
