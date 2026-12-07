#!/usr/bin/env bash
set -euo pipefail

# Simula una notificacion de pago desde com.android.shell usando adb
# con el formato real de Yape validado en la Etapa 1 (ARQUITECTURA §7).
# Solo funciona con la build de debug (la de release ignora com.android.shell).

# Evita que Git Bash / MSYS2 en Windows convierta argumentos como "S/ 25.50" o rutas.
export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL="*"

SERIAL=""
TIPO="pago"
TITULO=""
TEXTO=""
BIG_TEXT=""
TAG="yape-sim-$(date +%s)"

uso() {
  cat <<'EOF'
Uso: simular-pago.sh [-s <serial>] [--tipo <pago|otra-billetera|promocion>] [-t <titulo>] [-m <texto>] [-b <bigtext>] [--tag <tag>]

Opciones:
  -s, --serial <serial>     Serial del dispositivo o emulador adb (opcional)
      --tipo <tipo>         Tipo de notificacion: pago (defecto), otra-billetera, promocion
  -t, --title  <titulo>     Titulo de la notificacion (sobrescribe el defecto del tipo)
  -m, --text   <texto>      Texto principal de la notificacion (sobrescribe el defecto del tipo)
  -b, --big-text <bigtext>  Texto expandido EXTRA_BIG_TEXT (defecto: igual a --text)
      --tag    <tag>        Tag de la notificacion adb (defecto: yape-sim-<epoch>)
  -h, --help                Muestra esta ayuda
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    -s|--serial)
      SERIAL="${2:?Falta valor para $1}"
      shift 2
      ;;
    --tipo)
      TIPO="${2:?Falta valor para $1}"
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
    -b|--big-text)
      BIG_TEXT="${2:?Falta valor para $1}"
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

case "$TIPO" in
  pago)
    TITULO_DEFECTO="Confirmación de Pago"
    TEXTO_DEFECTO="Marta Rio* te envió un pago por S/ 25.50. El cód. de seguridad es: 264"
    ;;
  otra-billetera)
    TITULO_DEFECTO="Confirmación de Pago"
    TEXTO_DEFECTO="Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5"
    ;;
  promocion)
    TITULO_DEFECTO="Tu Claro se yapea"
    TEXTO_DEFECTO="Gana hasta S/ 3,000 con la ruleta 🎉"
    ;;
  *)
    echo "Tipo no reconocido: $TIPO (usa pago, otra-billetera o promocion)" >&2
    exit 1
    ;;
esac

if [[ -z "$TITULO" ]]; then
  TITULO="$TITULO_DEFECTO"
fi
if [[ -z "$TEXTO" ]]; then
  TEXTO="$TEXTO_DEFECTO"
fi
if [[ -z "$BIG_TEXT" ]]; then
  BIG_TEXT="$TEXTO"
fi

resolver_adb() {
  if command -v adb >/dev/null 2>&1; then
    command -v adb
    return 0
  fi
  local sdk_dir="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [[ -n "$sdk_dir" ]]; then
    if [[ -x "$sdk_dir/platform-tools/adb" ]]; then
      printf '%s\n' "$sdk_dir/platform-tools/adb"
      return 0
    fi
    if [[ -x "$sdk_dir/platform-tools/adb.exe" ]]; then
      printf '%s\n' "$sdk_dir/platform-tools/adb.exe"
      return 0
    fi
  fi
  return 1
}

ADB_BIN="$(resolver_adb || true)"
if [[ -z "$ADB_BIN" ]]; then
  echo "Error: no se encontro 'adb' en PATH ni en ANDROID_HOME/platform-tools." >&2
  exit 1
fi

ADB_ARGS=()
if [[ -n "$SERIAL" ]]; then
  ADB_ARGS=(-s "$SERIAL")
  ESTADO_SALIDA="$("$ADB_BIN" "${ADB_ARGS[@]}" get-state 2>&1 || true)"
  ESTADO_LIMPIO="${ESTADO_SALIDA//$'\r'/}"
  if [[ "$ESTADO_LIMPIO" != "device" ]]; then
    echo "Error: el dispositivo '$SERIAL' no esta listo ($ESTADO_LIMPIO)." >&2
    exit 1
  fi
else
  DISPOSITIVOS_LISTOS=0
  DISPOSITIVOS_OTROS=0
  while IFS= read -r linea; do
    linea="${linea//$'\r'/}"
    [[ -z "$linea" || "$linea" == "List of devices attached"* || "$linea" == \* ]] && continue
    estado="${linea##*$'\t'}"
    if [[ "$estado" == "device" ]]; then
      DISPOSITIVOS_LISTOS=$((DISPOSITIVOS_LISTOS + 1))
    else
      DISPOSITIVOS_OTROS=$((DISPOSITIVOS_OTROS + 1))
    fi
  done < <("$ADB_BIN" devices 2>/dev/null)

  if [[ "$DISPOSITIVOS_LISTOS" -eq 0 ]]; then
    if [[ "$DISPOSITIVOS_OTROS" -gt 0 ]]; then
      echo "Error: hay dispositivos conectados pero ninguno esta listo (revisa 'adb devices')." >&2
    else
      echo "Error: no hay ningun dispositivo o emulador adb conectado." >&2
    fi
    exit 1
  fi
  if [[ "$DISPOSITIVOS_LISTOS" -gt 1 ]]; then
    echo "Error: hay $DISPOSITIVOS_LISTOS dispositivos conectados; especifica uno con -s <serial>." >&2
    exit 1
  fi
fi

# Escapa comillas simples para /system/bin/sh en Android, preservando espacios, tildes y S/.
escapar_sh() {
  local valor="$1"
  local escapado="${valor//\'/\'\\\'\'}"
  printf "'%s'" "$escapado"
}

CMD_REMOTO="cmd notification post -S bigtext --bigtext $(escapar_sh "$BIG_TEXT") -t $(escapar_sh "$TITULO") $(escapar_sh "$TAG") $(escapar_sh "$TEXTO")"
printf '%s\n' "$CMD_REMOTO" | "$ADB_BIN" "${ADB_ARGS[@]}" shell sh
echo "Notificacion simulada enviada (tag=$TAG, titulo=$TITULO)."
