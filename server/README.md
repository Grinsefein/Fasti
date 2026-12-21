# ChronoSelf Self-Hosted Server & Standalone PWA

Lightweight, Nextcloud-style self-hostable calendar backend and installable Progressive Web App (PWA) for **ChronoSelf**.

## One-Command Setup

```bash
cd server
chmod +x setup.sh
./setup.sh            # defaults to port 8080, registration enabled
# or: ./setup.sh 8080 false
```

Or manually create `.env` (`JWT_SECRET`, `PORT`, `ALLOW_REGISTRATION`, `DB_PATH`) and run:

```bash
cd server
JWT_SECRET=$(openssl rand -hex 32) docker compose up -d --build
```

## Reverse Proxy (HTTPS for Remote Access & PWA Install)

Point Caddy, Nginx, or Traefik to `localhost:8080`. Example Caddyfile:

```caddy
cal.yourdomain.com {
    reverse_proxy localhost:8080
}
```

## Browser PWA & Endpoints

- `GET /` — Installable, auth-gated ChronoSelf PWA
- `GET /public/:slug` & `GET /public/:slug.ics` — Public read-only calendar & iCal feed
- `GET /api/v1/health` — Server health check
- `POST /api/v1/auth/register` & `/api/v1/auth/login` — Account auth
- `GET/POST/PATCH/DELETE /api/v1/calendars/:id/shares` — Internal calendar sharing (`VIEW`, `EDIT`, `MANAGE`)
- `POST /api/v1/calendars/:id/public-link` — Toggle or regenerate public share slug
- `POST /api/v1/sync` — Bidirectional delta sync across owned & shared calendars

---

## Shared Backend Contract v1 (vendored)

Fasti, Horrea and Instrumenta are **three independent repositories**. They must never be merged into a monorepo or share a root git repository. To keep authentication/SSO foundations aligned while preserving independent history, the backend contract layer is **vendored** into each repo:

- `server/src/shared/*.ts` — canonical shared modules (must be **byte-identical** in all three repos).
- `server/contract.manifest.json` — contract version, JWT claim keys, error codes and SHA-256 hashes of every vendored file.
- `server/test/contract.test.ts` — verifies manifest hashes, exported names, JWT claim shape, error codes and password formats.
- Workspace check: `bash scripts/verify-backend-contract.sh` (run from the workspace root; compares every repo against Fasti's copy).

### Vendored copy rule

1. Edit the shared source in one place only.
2. Copy the changed file(s) **byte-identically** to `server/src/shared/` in Fasti, Horrea and Instrumenta.
3. Recompute the SHA-256 entries in `contract.manifest.json` and copy the manifest to all three repos.
4. Run `npm test` in each server and `bash scripts/verify-backend-contract.sh` at the workspace root.
5. Never change only one repo's copy of a shared file.

### Layering

Backends follow the Immich-inspired layering: **controllers → services → repositories**, with shared middleware, routers, health payloads and error handling. Controllers handle HTTP only; services own business rules; repositories own SQL/DB access.

### Canonical endpoints

- `GET /api/v1/health` and legacy `GET /api/health`
- `POST /api/v1/auth/register`
- `POST /api/v1/auth/login`
- `GET /api/v1/auth/me` (Bearer token required)
- `GET /api/v1/auth/status`
- `POST /api/v1/auth/logout` (idempotent `204`)

Legacy per-app routes remain mounted as compatibility aliases (Fasti `/api/calendar/*` + legacy response fields; Horrea `/api/auth/*` + `/api/files*`; Instrumenta `/api/docs*` and WebSocket access until frontend login/SSO exists).

### Tokens

- Standard JWT **HS256** via `jose` (or `signSessionTokenSync`/`verifySessionTokenSync` with Node `crypto` for synchronous callers).
- Exact claim key set: `sub`, `email`, `name`, `username`, `role`, `iss`, `aud`, `iat`, `exp`.
- `iss` and `aud` are both `lateinlabs`.
- Default TTL: `TOKEN_TTL_DAYS=30` (days).
- Legacy Fasti tokens shaped `{ id, email, name }` (without `iss`/`aud`/`sub`) are accepted via verifier fallback.
- Horrea's previous opaque HMAC session tokens are intentionally invalidated; users log in once after upgrade.

### Passwords

- Current format: `scrypt$<saltHex>$<hashHex>` with Node scrypt defaults `N=16384, r=8, p=1, keylen=64`.
- Minimum password length for registration: **8 characters**.
- Legacy formats accepted and rehashed to the current format on successful login:
  - Horrea `salt:hash` scrypt hashes
  - Fasti `bcryptjs` bcrypt hashes
- Exports: `hashPassword`/`verifyPassword` (sync) and `hashPasswordAsync`/`verifyPasswordAsync` (async).

### Identity model and collisions

Canonical tables:

- `users(id, email, username, name, password_hash, role, created_at, updated_at)` with partial unique indexes on non-null `email` and `username`.
- `user_identities(provider, subject, user_id, email, created_at)` reserved for future SSO providers.

Identifiers are trimmed and lowercased; empty strings normalize to `NULL`. App-specific columns (e.g. Horrea `quota_bytes`, Fasti `secondary_tzid`/`working_hours_json`) remain on `users` and are passed via `UserRepository` `extraColumns`/`extras`.

Registration collision rules: same email → `EMAIL_TAKEN` (409); same username → `USERNAME_TAKEN` (409); cross-field email/username collision → `IDENTITY_CONFLICT` (409). Login resolves `@` identifiers by email-first with username fallback, otherwise username-first with email fallback. Registration is serialized per `AuthService` instance so uniqueness checks and first-user-admin election cannot race.

### Error codes

Error responses use `{ "error": "<message>", "code": "<CODE>", "details"?: ... }`. Contract codes:

`INVALID_INPUT`, `INVALID_CREDENTIALS`, `UNAUTHORIZED`, `FORBIDDEN`, `REGISTRATION_DISABLED`, `EMAIL_TAKEN`, `USERNAME_TAKEN`, `IDENTITY_CONFLICT`, `ADMIN_SETUP_REQUIRED`, `NOT_FOUND`, `CONFLICT`, `INTERNAL_ERROR`.

### Environment

Shared base keys parsed by `parseBaseEnv` (`server/.env` is loaded automatically; explicit process env wins):

`PORT`, `HOST`, `DATA_DIR`, `DB_PATH`, `JWT_SECRET`, `SESSION_SECRET`, `TOKEN_TTL_DAYS=30`, `ALLOW_REGISTRATION=true`, `PUBLIC_URL`, `SSO_ENABLED=false`, `SSO_ISSUER_URL`, `SSO_CLIENT_ID`, `SSO_CLIENT_SECRET`, `SSO_JWKS_URL`.

Per-app defaults and extra keys are documented in each server's `.env.example`.

### SSO reservation

SSO is not implemented yet. `GET /api/v1/auth/status` and health payloads expose `sso: { enabled: false, providers: [] }`. The `user_identities` table and shared `AuthService`/router are the integration points for future OIDC/SSO providers.
