#!/usr/bin/env bash
set -euo pipefail

# Genera una nueva migración SQL en formato goose en server/migrations/ a partir de
# los esquemas ent en server/ent/schema/, usando Atlas y una base de datos Postgres temporal.
#
# Requisitos:
#   - atlas CLI instalado en PATH
#   - docker disponible (o pasar ATLAS_DEV_URL con una base temporal limpia)
#
# Uso:
#   bash scripts/db-migrate-diff.sh <nombre_migracion>
#
# Ejemplo:
#   bash scripts/db-migrate-diff.sh crear_tablas_pagos

if [ "${1:-}" = "" ] || [ "${1:-}" = "-h" ] || [ "${1:-}" = "--help" ]; then
  echo "Uso: bash scripts/db-migrate-diff.sh <nombre_migracion>" >&2
  exit 1
fi

MIGRATION_NAME="$1"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if command -v atlas >/dev/null 2>&1; then
  ATLAS_BIN="atlas"
elif command -v atlas.exe >/dev/null 2>&1; then
  ATLAS_BIN="atlas.exe"
else
  echo "error: atlas CLI no encontrado en PATH" >&2
  exit 1
fi

DEV_URL="${ATLAS_DEV_URL:-docker://postgres/18.6/dev?search_path=public}"

cd "${ROOT_DIR}/server"
"${ATLAS_BIN}" migrate diff "${MIGRATION_NAME}" \
  --dir "file://migrations?format=goose" \
  --to "ent://ent/schema" \
  --dev-url "${DEV_URL}"
