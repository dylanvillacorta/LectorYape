#!/usr/bin/env bash
set -euo pipefail

# Genera server/internal/generated/api/openapi.gen.go desde contracts/openapi/openapi.yaml.
# Idempotente: ejecutarlo repetidas veces produce exactamente la misma salida.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export GOTOOLCHAIN="${GOTOOLCHAIN:-auto}"

if command -v go >/dev/null 2>&1; then
  GO_BIN="go"
elif command -v go.exe >/dev/null 2>&1; then
  GO_BIN="go.exe"
else
  echo "error: no se encontró go ni go.exe en PATH" >&2
  exit 1
fi

OAPI_VERSION="${OAPI_CODEGEN_VERSION:-v2.4.1}"

cd "${ROOT_DIR}/server"
mkdir -p internal/generated/api

LOCAL_OAPI=""
if command -v oapi-codegen >/dev/null 2>&1; then
  LOCAL_OAPI="oapi-codegen"
elif command -v oapi-codegen.exe >/dev/null 2>&1; then
  LOCAL_OAPI="oapi-codegen.exe"
fi

if [ -n "${LOCAL_OAPI}" ] && "${LOCAL_OAPI}" -version 2>/dev/null | tr -d '\r' | grep -qxF "${OAPI_VERSION}"; then
  "${LOCAL_OAPI}" -config oapi-codegen.yaml ../contracts/openapi/openapi.yaml
else
  "${GO_BIN}" run "github.com/oapi-codegen/oapi-codegen/v2/cmd/oapi-codegen@${OAPI_VERSION}" \
    -config oapi-codegen.yaml ../contracts/openapi/openapi.yaml
fi

"${GO_BIN}" fmt ./internal/generated/api
