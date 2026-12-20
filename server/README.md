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
