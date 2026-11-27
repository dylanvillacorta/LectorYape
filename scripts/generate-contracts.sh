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

OAPI_VERSION="${OAPI_CODEGEN_VERSION:-v2.6.0}"

cd "${ROOT_DIR}/server"
mkdir -p internal/generated/api

if command -v oapi-codegen >/dev/null 2>&1; then
  oapi-codegen -config oapi-codegen.yaml ../contracts/openapi/openapi.yaml
elif command -v oapi-codegen.exe >/dev/null 2>&1; then
  oapi-codegen.exe -config oapi-codegen.yaml ../contracts/openapi/openapi.yaml
else
  "${GO_BIN}" run "github.com/oapi-codegen/oapi-codegen/v2/cmd/oapi-codegen@${OAPI_VERSION}" \
    -config oapi-codegen.yaml ../contracts/openapi/openapi.yaml
fi

"${GO_BIN}" fmt ./internal/generated/api
