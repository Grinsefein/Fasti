#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

PORT="${1:-8080}"
ALLOW_REG="${2:-true}"
SECRET="$(openssl rand -hex 32 2>/dev/null || node -e "console.log(require('crypto').randomBytes(32).toString('hex'))")"

cat > .env <<EOF
PORT=${PORT}
DB_PATH=/data/chronoself.db
ALLOW_REGISTRATION=${ALLOW_REG}
JWT_SECRET=${SECRET}
EOF

echo "Generated .env with random JWT_SECRET on port ${PORT} (ALLOW_REGISTRATION=${ALLOW_REG})."
echo "Starting ChronoSelf server with Docker Compose..."
docker compose up -d --build
echo "ChronoSelf is running at http://localhost:${PORT} (PWA + REST API)"
