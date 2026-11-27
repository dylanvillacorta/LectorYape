#!/usr/bin/env bash
set -euo pipefail

# Actualiza el tag de la imagen de lectoryape-server en deploy/docker-compose.yml.
# Uso: bash scripts/bump-compose-tag.sh X.Y.Z

if [ "$#" -ne 1 ]; then
  echo "Uso: $0 X.Y.Z" >&2
  exit 1
fi

NEW_TAG="$1"
if ! [[ "${NEW_TAG}" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "error: la versión '${NEW_TAG}' no cumple con el formato X.Y.Z" >&2
  exit 1
fi

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COMPOSE_FILE="${COMPOSE_FILE:-${ROOT_DIR}/deploy/docker-compose.yml}"

if [ ! -f "${COMPOSE_FILE}" ]; then
  echo "error: no se encontró ${COMPOSE_FILE}" >&2
  exit 1
fi

IMAGE_PREFIX="ghcr.io/dylanvillacorta/lectoryape-server:"
if ! grep -qE "^[[:space:]]*image:[[:space:]]*${IMAGE_PREFIX}[0-9]+\.[0-9]+\.[0-9]+[[:space:]]*$" "${COMPOSE_FILE}"; then
  echo "error: no se encontró la línea de imagen ${IMAGE_PREFIX}X.Y.Z en ${COMPOSE_FILE}" >&2
  exit 1
fi

TMP_FILE="$(mktemp "${COMPOSE_FILE}.tmp.XXXXXX")"
trap 'rm -f "${TMP_FILE}"' EXIT

sed -E "s|^([[:space:]]*image:[[:space:]]*${IMAGE_PREFIX})[0-9]+\.[0-9]+\.[0-9]+([[:space:]]*)$|\1${NEW_TAG}\2|" "${COMPOSE_FILE}" > "${TMP_FILE}"
mv "${TMP_FILE}" "${COMPOSE_FILE}"

echo "Tag actualizado a ${NEW_TAG} en ${COMPOSE_FILE}"
