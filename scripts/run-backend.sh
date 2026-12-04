#!/usr/bin/env bash
# Starts the backend with settings from .env (if present).
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [ -f "$HERE/.env" ]; then
  set -a; . "$HERE/.env"; set +a
fi
: "${NEO4J_PASSWORD:?NEO4J_PASSWORD is not set (copy .env.example to .env)}"
cd "$HERE/backend"
exec mvn -q spring-boot:run
