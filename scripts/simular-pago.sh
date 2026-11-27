#!/usr/bin/env bash
set -euo pipefail

# Simula una notificacion de pago desde com.android.shell usando adb.
# Solo funciona con la build de debug (la de release ignora com.android.shell).
# NOTA: El titulo y texto por defecto son un formato de ejemplo tipo Yape;
# el formato real se ajustara tras la validacion manual de la Etapa 1 (ARQUITECTURA §7).

SERIAL=""
TITULO="Yape!"
TEXTO="Juan Perez te envio un pago por S/ 25.50"
TAG="yape-sim-$(date +%s)"

uso() {
  cat <<'EOF'
Uso: simular-pago.sh [-s <serial>] [-t <titulo>] [-m <texto>] [--tag <tag>]

Opciones:
  -s, --serial <serial>  Serial del dispositivo o emulador adb (opcional)
  -t, --title  <titulo>  Titulo de la notificacion (defecto: "Yape!")
  -m, --text   <texto>   Texto/cuerpo bigtext (defecto: ejemplo tipo Yape)
      --tag    <tag>     Tag de la notificacion adb (defecto: yape-sim-<epoch>)
  -h, --help             Muestra esta ayuda
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    -s|--serial)
      SERIAL="${2:?Falta valor para $1}"
      shift 2
      ;;
    -t|--title)
      TITULO="${2:?Falta valor para $1}"
      shift 2
      ;;
    -m|--text)
      TEXTO="${2:?Falta valor para $1}"
      shift 2
      ;;
    --tag)
      TAG="${2:?Falta valor para $1}"
      shift 2
      ;;
    -h|--help)
      uso
      exit 0
      ;;
    *)
      echo "Argumento no reconocido: $1" >&2
      uso >&2
      exit 1
      ;;
  esac
done

ADB_ARGS=()
if [[ -n "$SERIAL" ]]; then
  ADB_ARGS=(-s "$SERIAL")
fi

adb "${ADB_ARGS[@]}" shell cmd notification post -S bigtext -t "$TITULO" "$TAG" "$TEXTO"
echo "Notificacion simulada enviada (tag=$TAG, titulo=$TITULO)."
