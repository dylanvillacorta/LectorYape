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

normalize_lf_dir() {
  local dir="$1"
  local changed=0
  local tmp_file
  for f in "${dir}"/*.sql "${dir}/atlas.sum"; do
    [ -f "${f}" ] || continue
    if grep -q $'\r' "${f}"; then
      tmp_file="$(mktemp)"
      tr -d '\r' < "${f}" > "${tmp_file}"
      mv "${tmp_file}" "${f}"
      if [[ "${f}" == *.sql ]]; then
        changed=1
      fi
    fi
  done
  return "${changed}"
}

cd "${ROOT_DIR}/server"
normalize_lf_dir "migrations" || true

"${ATLAS_BIN}" migrate diff "${MIGRATION_NAME}" \
  --dir "file://migrations?format=goose" \
  --to "ent://ent/schema" \
  --dev-url "${DEV_URL}"

if ! normalize_lf_dir "migrations"; then
  "${ATLAS_BIN}" migrate hash --dir "file://migrations?format=goose"
  normalize_lf_dir "migrations" || true
fi

"${ATLAS_BIN}" migrate validate --dir "file://migrations?format=goose"
