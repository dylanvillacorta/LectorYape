#!/usr/bin/env bash
set -euo pipefail

# Construye la imagen Docker del servidor, la arranca contra el Postgres de desarrollo
# en un puerto libre del rango 30622-30639, verifica migraciones aplicadas, GET /health 200,
# el HEALTHCHECK del contenedor y ejecución como usuario no-root, y limpia al terminar.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COMPOSE_FILE="${ROOT_DIR}/deploy/compose.dev.yml"
IMAGE_TAG="lectoryape-server:verify"
CONTAINER_NAME="lectoryape-server-verify-$$"
STARTED_POSTGRES=0

DOCKER_PATH_STYLE="posix"
if command -v docker >/dev/null 2>&1; then
  DOCKER_BIN="docker"
  if command -v cygpath >/dev/null 2>&1; then
    DOCKER_PATH_STYLE="cyg"
  fi
elif command -v docker.exe >/dev/null 2>&1; then
  DOCKER_BIN="docker.exe"
  # Rama opcional para WSL cuando solo está disponible docker.exe de Windows.
  if command -v wslpath >/dev/null 2>&1; then
    DOCKER_PATH_STYLE="wsl"
  elif command -v cygpath >/dev/null 2>&1; then
    DOCKER_PATH_STYLE="cyg"
  fi
else
  echo "error: no se encontró docker ni docker.exe en PATH" >&2
  exit 1
fi

to_docker_path() {
  local p="$1"
  if [ "${DOCKER_PATH_STYLE}" = "wsl" ] && command -v wslpath >/dev/null 2>&1; then
    wslpath -w "${p}"
  elif [ "${DOCKER_PATH_STYLE}" = "cyg" ] && command -v cygpath >/dev/null 2>&1; then
    cygpath -w "${p}"
  else
    printf '%s\n' "${p}"
  fi
}

BUILD_CTX="$(to_docker_path "${ROOT_DIR}")"
DOCKERFILE_PATH="$(to_docker_path "${ROOT_DIR}/server/Dockerfile")"
COMPOSE_FILE_ARG="$(to_docker_path "${COMPOSE_FILE}")"

cleanup() {
  "${DOCKER_BIN}" rm -f "${CONTAINER_NAME}" >/dev/null 2>&1 || true
  if [ "${STARTED_POSTGRES}" -eq 1 ]; then
    "${DOCKER_BIN}" compose -f "${COMPOSE_FILE_ARG}" down >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

find_free_port() {
  for port in $(seq 30622 30639); do
    if ! (echo >/dev/tcp/127.0.0.1/"${port}") >/dev/null 2>&1; then
      echo "${port}"
      return 0
    fi
  done
  return 1
}

echo "[1/6] Construyendo imagen ${IMAGE_TAG}..."
"${DOCKER_BIN}" build -f "${DOCKERFILE_PATH}" -t "${IMAGE_TAG}" --build-arg VERSION=verify "${BUILD_CTX}"

echo "[2/6] Verificando Postgres de desarrollo..."
PG_CONTAINER="$("${DOCKER_BIN}" compose -f "${COMPOSE_FILE_ARG}" ps -q postgres 2>/dev/null | tr -d '\r' || true)"
if [ -z "${PG_CONTAINER}" ] || [ "$("${DOCKER_BIN}" inspect -f '{{.State.Running}}' "${PG_CONTAINER}" 2>/dev/null | tr -d '\r' || echo false)" != "true" ]; then
  "${DOCKER_BIN}" compose -f "${COMPOSE_FILE_ARG}" up -d --wait postgres
  PG_CONTAINER="$("${DOCKER_BIN}" compose -f "${COMPOSE_FILE_ARG}" ps -q postgres | tr -d '\r')"
  STARTED_POSTGRES=1
fi

NETWORK_NAME="$("${DOCKER_BIN}" inspect -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}}{{end}}' "${PG_CONTAINER}" | tr -d '\r')"
FREE_PORT="$(find_free_port)" || {
  echo "error: no hay puertos libres en el rango 30622-30639" >&2
  exit 1
}

echo "[3/6] Arrancando ${CONTAINER_NAME} en puerto ${FREE_PORT}..."
"${DOCKER_BIN}" run -d \
  --name "${CONTAINER_NAME}" \
  --network "${NETWORK_NAME}" \
  -p "${FREE_PORT}:8080" \
  -e HTTP_ADDR=":8080" \
  -e DATABASE_URL="postgres://lectoryape:lectoryape_dev_password@postgres:5432/lectoryape?sslmode=disable" \
  -e TOKEN_APP="verify-only-token-app-32-chars-0001" \
  -e TOKEN_LECTURA="verify-only-token-lectura-32ch-0002" \
  "${IMAGE_TAG}" >/dev/null

echo "[4/6] Esperando GET /health -> 200..."
HEALTH_OK=0
for _ in $(seq 1 30); do
  if curl -fsS "http://127.0.0.1:${FREE_PORT}/health" >/dev/null 2>&1; then
    HEALTH_OK=1
    break
  fi
  sleep 1
done

if [ "${HEALTH_OK}" -ne 1 ]; then
  echo "error: GET /health no respondió 200 a tiempo" >&2
  "${DOCKER_BIN}" logs "${CONTAINER_NAME}" || true
  exit 1
fi

HEALTH_BODY="$(curl -fsS "http://127.0.0.1:${FREE_PORT}/health")"
echo "GET /health -> 200: ${HEALTH_BODY}"

echo "[5/6] Esperando HEALTHCHECK Docker -> healthy..."
DOCKER_HEALTH="unknown"
for _ in $(seq 1 25); do
  DOCKER_HEALTH="$("${DOCKER_BIN}" inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "${CONTAINER_NAME}" | tr -d '\r')"
  if [ "${DOCKER_HEALTH}" = "healthy" ]; then
    break
  fi
  sleep 1
done
if [ "${DOCKER_HEALTH}" != "healthy" ]; then
  echo "error: HEALTHCHECK del contenedor no alcanzó healthy (estado: ${DOCKER_HEALTH})" >&2
  "${DOCKER_BIN}" inspect -f '{{json .State.Health}}' "${CONTAINER_NAME}" || true
  "${DOCKER_BIN}" logs "${CONTAINER_NAME}" || true
  exit 1
fi
echo "HEALTHCHECK Docker: ${DOCKER_HEALTH}"

echo "[6/6] Verificando usuario no-root y migraciones aplicadas..."
CONTAINER_USER="$("${DOCKER_BIN}" inspect -f '{{.Config.User}}' "${CONTAINER_NAME}" | tr -d '\r')"
if [ -z "${CONTAINER_USER}" ] || [ "${CONTAINER_USER}" = "0" ] || [ "${CONTAINER_USER}" = "root" ] || [ "${CONTAINER_USER}" = "0:0" ]; then
  echo "error: el contenedor corre como usuario privilegiado (${CONTAINER_USER})" >&2
  exit 1
fi
echo "Usuario del contenedor: ${CONTAINER_USER}"

APPLIED_MIGRATIONS="$("${DOCKER_BIN}" exec "${PG_CONTAINER}" psql -U lectoryape -d lectoryape -tAc "SELECT count(*) FROM goose_db_version WHERE is_applied = true;" | tr -d '[:space:]')"
if [ -z "${APPLIED_MIGRATIONS}" ] || [ "${APPLIED_MIGRATIONS}" -lt 1 ]; then
  echo "error: no se detectaron migraciones goose aplicadas (${APPLIED_MIGRATIONS})" >&2
  exit 1
fi
echo "Migraciones aplicadas en goose_db_version: ${APPLIED_MIGRATIONS}"

echo "verify-docker.sh: OK"
