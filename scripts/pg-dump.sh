#!/usr/bin/env bash
set -euo pipefail

# Respaldo de solo lectura de una base de datos Postgres mediante DATABASE_URL.
# Genera un archivo en formato custom (.dump) con fecha en el directorio actual
# o en la ruta indicada como primer argumento.
#
# Uso:
#   DATABASE_URL="postgres://usuario:clave@host:5432/bd?sslmode=require" bash scripts/pg-dump.sh [ruta_salida.dump]
#
# Requisitos:
#   - Variable de entorno DATABASE_URL definida.
#   - `pg_dump` instalado localmente o `docker` disponible para usar `postgres:18.6-alpine`.
#
# Este script nunca escribe en la base de datos.

if [ -z "${DATABASE_URL:-}" ]; then
  echo "error: la variable DATABASE_URL es obligatoria" >&2
  exit 1
fi

TIMESTAMP="$(date +%Y%m%d_%H%M%S)"
OUTPUT_FILE="${1:-lectoryape_${TIMESTAMP}.dump}"
OUTPUT_DIR="$(cd "$(dirname "${OUTPUT_FILE}")" && pwd)"
OUTPUT_NAME="$(basename "${OUTPUT_FILE}")"

if command -v pg_dump >/dev/null 2>&1; then
  pg_dump --format=custom --no-owner --no-acl --file="${OUTPUT_DIR}/${OUTPUT_NAME}" "${DATABASE_URL}"
elif command -v docker >/dev/null 2>&1; then
  docker run --rm \
    -v "${OUTPUT_DIR}:/backups" \
    postgres:18.6-alpine \
    pg_dump --format=custom --no-owner --no-acl --file="/backups/${OUTPUT_NAME}" "${DATABASE_URL}"
else
  echo "error: no se encontró pg_dump ni docker en PATH" >&2
  exit 1
fi

echo "Respaldo generado en ${OUTPUT_DIR}/${OUTPUT_NAME}"
