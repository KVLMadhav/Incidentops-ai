#!/bin/sh
# Linux/macOS: creates .env with random local secrets if it is missing, then builds and starts the stack. Same job as start.ps1.
set -eu
cd "$(dirname "$0")/.."
if [ ! -f .env ]; then
  umask 077
  {
    echo "DB_PASSWORD=$(openssl rand -hex 24)"
    echo "JWT_SECRET_BASE64=$(openssl rand -base64 48 | tr -d '\n')"
    echo "BOOTSTRAP_ADMIN_ENABLED=true"
    echo "BOOTSTRAP_ADMIN_EMAIL=admin@incidentops.local"
    echo "BOOTSTRAP_ADMIN_PASSWORD=$(openssl rand -hex 24)"
    echo "AI_ENABLED=true"
    echo "AI_PROVIDER=fake"
  } > .env
  echo "Created .env with random local secrets. Do not commit it."
fi
docker compose up --build -d --wait --wait-timeout 360
echo "Open http://localhost:5173. The administrator login is in .env."
