#!/usr/bin/env bash
set -euo pipefail

# Gestiona el entorno de desarrollo local (Postgres 18.6 en 30621 y servidor en 30620).
# Uso: bash scripts/run-compose-dev.sh [up|down|recreate|logs|ps]

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COMPOSE_FILE="${ROOT_DIR}/deploy/compose.dev.yml"
ACTION="${1:-up}"

if command -v docker >/dev/null 2>&1; then
  DOCKER_BIN="docker"
  if command -v cygpath >/dev/null 2>&1; then
    COMPOSE_FILE="$(cygpath -w "${COMPOSE_FILE}")"
  fi
elif command -v docker.exe >/dev/null 2>&1; then
  DOCKER_BIN="docker.exe"
  # Rama opcional para WSL cuando solo está disponible docker.exe de Windows.
  if command -v wslpath >/dev/null 2>&1; then
    COMPOSE_FILE="$(wslpath -w "${COMPOSE_FILE}")"
  elif command -v cygpath >/dev/null 2>&1; then
    COMPOSE_FILE="$(cygpath -w "${COMPOSE_FILE}")"
  fi
else
  echo "error: no se encontró docker ni docker.exe en PATH" >&2
  exit 1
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
