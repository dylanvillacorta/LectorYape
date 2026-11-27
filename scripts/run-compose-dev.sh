#!/usr/bin/env bash
set -euo pipefail

# Gestiona el entorno de desarrollo local (Postgres 18.6 en 30621 y servidor en 30620).
# Uso: bash scripts/run-compose-dev.sh [up|down|recreate|logs|ps]

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COMPOSE_FILE="${ROOT_DIR}/deploy/compose.dev.yml"
ACTION="${1:-up}"

if command -v docker.exe >/dev/null 2>&1; then
  DOCKER_BIN="docker.exe"
  COMPOSE_FILE="$(wslpath -w "${COMPOSE_FILE}")"
else
  DOCKER_BIN="docker"
fi

case "${ACTION}" in
  up)
    "${DOCKER_BIN}" compose -f "${COMPOSE_FILE}" up -d --build --wait
    ;;
  down)
    "${DOCKER_BIN}" compose -f "${COMPOSE_FILE}" down
    ;;
  recreate)
    "${DOCKER_BIN}" compose -f "${COMPOSE_FILE}" down -v
    "${DOCKER_BIN}" compose -f "${COMPOSE_FILE}" up -d --build --wait
    ;;
  logs)
    "${DOCKER_BIN}" compose -f "${COMPOSE_FILE}" logs -f
    ;;
  ps)
    "${DOCKER_BIN}" compose -f "${COMPOSE_FILE}" ps
    ;;
  *)
    echo "Uso: bash scripts/run-compose-dev.sh [up|down|recreate|logs|ps]" >&2
    exit 1
    ;;
esac
