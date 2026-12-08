#!/usr/bin/env bash
set -euo pipefail

# Prueba de resistencia, supervivencia y memoria en el emulador lectoryape-api33.
# Uso: bash scripts/emulator-check.sh
# Variables opcionales:
#   N_RAFAGA=200                 Pagos de la rafaga inicial
#   K_REINICIO=5                 Pagos pendientes antes de reiniciar
#   M_SIN_RED=20                 Pagos durante falta de red (modo avion)
#   K_DOZE=5                     Pagos durante Doze
#   MEM_WAIT_SEC=120             Espera de estabilizacion antes de medir memoria (segundos)
#   MEM_SAMPLES=3                Numero de muestras de dumpsys meminfo
#   MEM_INTERVAL_SEC=30          Intervalo entre muestras de memoria (segundos)
#   PSS_LIMIT_KB=51200           Limite maximo de mediana TOTAL PSS (50 MB = 51200 KB)
#   TIMEOUT_BOOT_SEC=180         Tiempo limite para boot del emulador (segundos)
#   TIMEOUT_EMU_DETECT_SEC=60    Tiempo limite para detectar emulator-* en adb (segundos)
#   TIMEOUT_SERVER_SEC=30        Tiempo limite para GET /health del servidor (segundos)
#   TIMEOUT_INIT_APP_SEC=20      Tiempo limite para arranque inicial de servicio/listener (segundos)
#   TIMEOUT_RAFAGA_SEC=180       Tiempo limite para publicar la rafaga inicial (segundos)
#   TIMEOUT_SYNC_SEC=120         Tiempo limite para sincronizar tras reinicio/red/Doze (segundos)
#   TIMEOUT_LOCAL_SEC=60         Tiempo limite para confirmar guardado local en Room (segundos)
#   TIMEOUT_REBOOT_SVC_SEC=60    Tiempo limite para KeepaliveService tras BOOT_COMPLETED (segundos)
#   TIMEOUT_LATIDO_SEC=360       Tiempo limite para verificar dispositivo en linea en /v1/estado (segundos).
#                                El latido se envia cada 300 s: si el ultimo salio con un pago aun pendiente,
#                                pendientes solo llega a 0 en el siguiente latido, asi que se espera mas de un ciclo.
#
# Criterio de memoria (presupuesto de 50 MB de TOTAL PSS, del telefono de produccion, que usa el APK de release):
#   - Si LECTORYAPE_KEYSTORE_PATH, LECTORYAPE_KEYSTORE_PASSWORD, LECTORYAPE_KEY_ALIAS y
#     LECTORYAPE_KEY_PASSWORD estan las cuatro definidas, decide la mediana del APK de release firmado
#     (falla si supera PSS_LIMIT_KB); la medicion de debug se imprime como INFORMATIVO y no hace fallar.
#   - Si no estan definidas, decide la medicion del APK de debug.

export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL="*"

# Evita que proxies del entorno intercepten el servidor local (127.0.0.1 / localhost).
for _p in 127.0.0.1 localhost; do
  case ",${no_proxy:-}," in
    *",${_p},"*) ;;
    *) no_proxy="${no_proxy:+${no_proxy},}${_p}" ;;
  esac
  case ",${NO_PROXY:-}," in
    *",${_p},"*) ;;
    *) NO_PROXY="${NO_PROXY:+${NO_PROXY},}${_p}" ;;
  esac
done
export no_proxy NO_PROXY

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COMPOSE_FILE="${ROOT_DIR}/deploy/compose.dev.yml"
AVD_NAME="lectoryape-api33"
SYSTEM_IMAGE="system-images;android-33;google_apis;x86_64"
PKG_DEBUG="com.dylanvillacorta.lectoryape.debug"
PKG_RELEASE="com.dylanvillacorta.lectoryape"
LISTENER_REL="com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService"
KEEPALIVE_REL="com.dylanvillacorta.lectoryape.keepalive.KeepaliveService"
DEBUG_CONFIG_ACTIVITY="${PKG_DEBUG}/com.dylanvillacorta.lectoryape.debug.DebugConfigActivity"
DEBUG_STATUS_RECEIVER="${PKG_DEBUG}/com.dylanvillacorta.lectoryape.debug.DebugStatusReceiver"
DEBUG_STATUS_ACTION="com.dylanvillacorta.lectoryape.debug.ESTADO_PAGOS"
SERVER_HOST_URL="http://127.0.0.1:30620"
SERVER_EMU_URL="http://10.0.2.2:30620"
PSS_LIMIT_KB="${PSS_LIMIT_KB:-51200}"
MEM_DECIDE_RELEASE=0
if [[ -n "${LECTORYAPE_KEYSTORE_PATH:-}" && -n "${LECTORYAPE_KEYSTORE_PASSWORD:-}" && -n "${LECTORYAPE_KEY_ALIAS:-}" && -n "${LECTORYAPE_KEY_PASSWORD:-}" ]]; then MEM_DECIDE_RELEASE=1; fi

N_RAFAGA="${N_RAFAGA:-200}"
K_REINICIO="${K_REINICIO:-5}"
M_SIN_RED="${M_SIN_RED:-20}"
K_DOZE="${K_DOZE:-5}"
MEM_WAIT_SEC="${MEM_WAIT_SEC:-120}"
MEM_SAMPLES="${MEM_SAMPLES:-3}"
MEM_INTERVAL_SEC="${MEM_INTERVAL_SEC:-30}"
TIMEOUT_BOOT_SEC="${TIMEOUT_BOOT_SEC:-180}"
TIMEOUT_EMU_DETECT_SEC="${TIMEOUT_EMU_DETECT_SEC:-60}"
TIMEOUT_SERVER_SEC="${TIMEOUT_SERVER_SEC:-30}"
TIMEOUT_INIT_APP_SEC="${TIMEOUT_INIT_APP_SEC:-20}"
TIMEOUT_RAFAGA_SEC="${TIMEOUT_RAFAGA_SEC:-180}"
TIMEOUT_SYNC_SEC="${TIMEOUT_SYNC_SEC:-120}"
TIMEOUT_LOCAL_SEC="${TIMEOUT_LOCAL_SEC:-60}"
TIMEOUT_REBOOT_SVC_SEC="${TIMEOUT_REBOOT_SVC_SEC:-60}"
# 360 s: mas de un ciclo de latido (300 s); con 60 s fallaba si el ultimo latido salio con un pago pendiente.
TIMEOUT_LATIDO_SEC="${TIMEOUT_LATIDO_SEC:-360}"

LOCK_DIR="${TMPDIR:-/tmp}/lectoryape-emulator.lock"
LOCK_HELD=0
EMU_STARTED=0
EMU_PID=""
EMU_SERIAL=""
SERVER_STARTED=0

RES_AVD="NO_EJECUTADO"
RES_SERVER="NO_EJECUTADO"
RES_INSTALACION="NO_EJECUTADO"
RES_RAFAGA="NO_EJECUTADO"
RES_RESUMEN_GRUPO="NO_EJECUTADO"
RES_OTRA_BILLETERA="NO_EJECUTADO"
RES_PROMOCION="NO_EJECUTADO"
RES_REINICIO="NO_EJECUTADO"
RES_SIN_RED="NO_EJECUTADO"
RES_DOZE="NO_EJECUTADO"
RES_LATIDO="NO_EJECUTADO"
RES_MEM_DEBUG="NO_EJECUTADO"
RES_MEM_RELEASE="OMITIDO"
PSS_DEBUG_MEDIANA_KB="N/A"
PSS_RELEASE_MEDIANA_KB="N/A"
CURRENT_STEP_VAR=""

set_paso_actual() {
  CURRENT_STEP_VAR="$1"
}

marcar_paso_ok() {
  printf -v "$1" '%s' "OK"
  CURRENT_STEP_VAR=""
}

log() {
  printf '[%s] %s\n' "$(date '+%H:%M:%S')" "$*"
}

die() {
  echo "ERROR: $*" >&2
  exit 1
}

to_posix_path() {
  local p="$1"
  if command -v cygpath >/dev/null 2>&1; then
    cygpath -u "$p"
  else
    printf '%s\n' "$p"
  fi
}

to_native_path() {
  local p="$1"
  if command -v cygpath >/dev/null 2>&1; then
    cygpath -w "$p"
  else
    printf '%s\n' "$p"
  fi
}

resolver_sdk_dir() {
  local candidatos=()
  if [[ -n "${ANDROID_HOME:-}" ]]; then
    candidatos+=("$(to_posix_path "${ANDROID_HOME}")")
  fi
  if [[ -n "${ANDROID_SDK_ROOT:-}" ]]; then
    candidatos+=("$(to_posix_path "${ANDROID_SDK_ROOT}")")
  fi
  if [[ -n "${LOCALAPPDATA:-}" ]]; then
    candidatos+=("$(to_posix_path "${LOCALAPPDATA}")/Android/Sdk")
  fi
  candidatos+=("${HOME}/Android/Sdk" "${HOME}/Library/Android/sdk" "/c/Android")
  for dir in "${candidatos[@]}"; do
    if [[ -d "${dir}" ]]; then
      printf '%s\n' "${dir}"
      return 0
    fi
  done
  return 1
}

resolver_bin_en_sdk() {
  local nombre="$1"
  shift
  local ruta
  for ruta in "$@"; do
    if [[ -x "${ruta}" || -f "${ruta}" ]]; then
      printf '%s\n' "${ruta}"
      return 0
    fi
  done
  if command -v "${nombre}" >/dev/null 2>&1; then
    command -v "${nombre}"
    return 0
  fi
  return 1
}

resolver_python() {
  local candidatos=()
  if [[ -n "${PYTHON_BIN:-}" ]]; then
    candidatos+=("$(to_posix_path "${PYTHON_BIN}")")
  fi
  candidatos+=(python3 python /c/Python314/python.exe /c/Python313/python.exe /c/Python312/python.exe /c/Python311/python.exe)
  local cand
  for cand in "${candidatos[@]}"; do
    if command -v "${cand}" >/dev/null 2>&1 || [[ -x "${cand}" ]]; then
      if "${cand}" -c "import sys, json; assert sys.version_info[0] == 3" >/dev/null 2>&1; then
        command -v "${cand}" 2>/dev/null || printf '%s\n' "${cand}"
        return 0
      fi
    fi
  done
  return 1
}

resolver_docker() {
  if command -v docker >/dev/null 2>&1; then
    DOCKER_BIN="docker"
    if command -v cygpath >/dev/null 2>&1; then
      DOCKER_PATH_STYLE="cyg"
    else
      DOCKER_PATH_STYLE="posix"
    fi
  elif command -v docker.exe >/dev/null 2>&1; then
    DOCKER_BIN="docker.exe"
    if command -v wslpath >/dev/null 2>&1; then
      DOCKER_PATH_STYLE="wsl"
    elif command -v cygpath >/dev/null 2>&1; then
      DOCKER_PATH_STYLE="cyg"
    else
      DOCKER_PATH_STYLE="posix"
    fi
  else
    return 1
  fi
}

to_docker_path() {
  local p="$1"
  if [[ "${DOCKER_PATH_STYLE}" == "wsl" ]] && command -v wslpath >/dev/null 2>&1; then
    wslpath -w "${p}"
  elif [[ "${DOCKER_PATH_STYLE}" == "cyg" ]] && command -v cygpath >/dev/null 2>&1; then
    cygpath -w "${p}"
  else
    printf '%s\n' "${p}"
  fi
}

adquirir_candado() {
  if mkdir "${LOCK_DIR}" 2>/dev/null; then
    printf '%s\n' "$$" > "${LOCK_DIR}/pid"
    LOCK_HELD=1
    return 0
  fi

  if [[ -f "${LOCK_DIR}/pid" ]]; then
    local pid_existente
    pid_existente="$(tr -d '[:space:]' < "${LOCK_DIR}/pid" || true)"
    if [[ -n "${pid_existente}" ]] && ! kill -0 "${pid_existente}" 2>/dev/null; then
      log "Eliminando candado huerfano (PID ${pid_existente} no activo)..."
      rm -rf "${LOCK_DIR}"
      if mkdir "${LOCK_DIR}" 2>/dev/null; then
        printf '%s\n' "$$" > "${LOCK_DIR}/pid"
        LOCK_HELD=1
        return 0
      fi
    fi
  fi

  die "El candado del emulador ya esta ocupado (${LOCK_DIR}). Solo puede correr una instancia a la vez."
}

imprimir_resumen() {
  echo ""
  echo "==================== RESUMEN EMULATOR-CHECK ===================="
  printf 'AVD y arranque:          %s\n' "${RES_AVD}"
  printf 'Servidor desarrollo:     %s\n' "${RES_SERVER}"
  printf 'Instalacion y config:    %s\n' "${RES_INSTALACION}"
  printf 'Rafaga (%s pagos):      %s\n' "${N_RAFAGA}" "${RES_RAFAGA}"
  printf 'Resumen de grupo (0 pag): %s\n' "${RES_RESUMEN_GRUPO}"
  printf 'Otra billetera (1 pago): %s\n' "${RES_OTRA_BILLETERA}"
  printf 'Promocion (0 pagos):     %s\n' "${RES_PROMOCION}"
  printf 'Reinicio (BOOT_COMP.):   %s\n' "${RES_REINICIO}"
  printf 'Falta de red (%s pagos): %s\n' "${M_SIN_RED}" "${RES_SIN_RED}"
  printf 'Doze (%s pagos):         %s\n' "${K_DOZE}" "${RES_DOZE}"
  printf 'Latido /v1/estado:       %s\n' "${RES_LATIDO}"
  printf 'Memoria debug (PSS):     %s (%s KB)\n' "${RES_MEM_DEBUG}" "${PSS_DEBUG_MEDIANA_KB}"
  printf 'Memoria release (PSS):   %s (%s KB)\n' "${RES_MEM_RELEASE}" "${PSS_RELEASE_MEDIANA_KB}"
  echo "================================================================"
}

cleanup() {
  local exit_code=$?
  set +e
  trap - INT TERM EXIT

  if [[ "${exit_code}" -ne 0 && -n "${CURRENT_STEP_VAR}" ]]; then
    printf -v "${CURRENT_STEP_VAR}" '%s' "FALLO"
  fi

  if [[ "${EMU_STARTED}" -eq 1 ]]; then
    log "Limpiando emulador..."
    if [[ -n "${EMU_SERIAL}" ]]; then
      "${ADB_BIN}" -s "${EMU_SERIAL}" emu kill >/dev/null 2>&1 || true
    fi
    if [[ -n "${EMU_PID}" ]]; then
      for _ in $(seq 1 20); do
        if ! kill -0 "${EMU_PID}" 2>/dev/null; then
          break
        fi
        sleep 1
      done
      kill -9 "${EMU_PID}" >/dev/null 2>&1 || true
    fi
  fi

  if [[ "${SERVER_STARTED}" -eq 1 ]]; then
    log "Bajando servidor de desarrollo..."
    bash "${ROOT_DIR}/scripts/run-compose-dev.sh" down >/dev/null 2>&1 || true
  fi

  if [[ "${LOCK_HELD}" -eq 1 ]]; then
    rm -rf "${LOCK_DIR}"
    LOCK_HELD=0
  fi

  imprimir_resumen
  exit "${exit_code}"
}
on_signal() {
  local sig="$1"
  echo "" >&2
  log "Senal ${sig} recibida; ejecutando limpieza..." >&2
  if [[ "${sig}" == "INT" ]]; then
    exit 130
  fi
  exit 143
}

trap 'on_signal INT' INT
trap 'on_signal TERM' TERM
trap cleanup EXIT

# --- Resolucion de herramientas ---
SDK_DIR="$(resolver_sdk_dir)" || die "No se encontro Android SDK (define ANDROID_HOME o ANDROID_SDK_ROOT)."
export ANDROID_HOME="${ANDROID_HOME:-$(to_native_path "${SDK_DIR}")}"

ADB_BIN="$(resolver_bin_en_sdk adb "${SDK_DIR}/platform-tools/adb" "${SDK_DIR}/platform-tools/adb.exe")" \
  || die "No se encontro adb."
EMULATOR_BIN="$(resolver_bin_en_sdk emulator "${SDK_DIR}/emulator/emulator" "${SDK_DIR}/emulator/emulator.exe")" \
  || die "No se encontro emulator."
AVDMANAGER_BIN="$(resolver_bin_en_sdk avdmanager "${SDK_DIR}/cmdline-tools/latest/bin/avdmanager" "${SDK_DIR}/cmdline-tools/latest/bin/avdmanager.bat")" \
  || die "No se encontro avdmanager."
PYTHON_BIN="$(resolver_python)" || die "No se encontro Python 3 funcional."
resolver_docker || die "No se encontro docker ni docker.exe."
command -v curl >/dev/null 2>&1 || die "No se encontro curl."

COMPOSE_FILE_DOCKER="$(to_docker_path "${COMPOSE_FILE}")"

# --- Helpers de emulador y servidor ---
adb_emu() {
  "${ADB_BIN}" -s "${EMU_SERIAL}" "$@"
}

leer_token_compose() {
  local var_name="$1"
  "${PYTHON_BIN}" -c '
import re, sys
txt = sys.stdin.read()
pat = r"^\s*" + re.escape(sys.argv[1]) + r":\s*\"?([^\"\r\n#]+)\"?"
m = re.search(pat, txt, re.M)
if not m:
    sys.exit(1)
print(m.group(1).strip())
' "${var_name}" < "${COMPOSE_FILE}"
}

esperar_boot_emulador() {
  local serial="$1"
  local timeout_sec="${TIMEOUT_BOOT_SEC}"
  local inicio
  inicio="$(date +%s)"

  log "Esperando a que ${serial} responda por adb..."
  "${ADB_BIN}" -s "${serial}" wait-for-device

  while true; do
    local boot_completed dev_boot pm_ok
    boot_completed="$("${ADB_BIN}" -s "${serial}" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r[:space:]' || true)"
    dev_boot="$("${ADB_BIN}" -s "${serial}" shell getprop dev.bootcomplete 2>/dev/null | tr -d '\r[:space:]' || true)"
    pm_ok="$("${ADB_BIN}" -s "${serial}" shell pm path android 2>/dev/null | tr -d '\r[:space:]' || true)"
    if [[ "${boot_completed}" == "1" && "${dev_boot}" == "1" && -n "${pm_ok}" ]]; then
      break
    fi
    if (( "$(date +%s)" - inicio >= timeout_sec )); then
      die "Timeout esperando boot completo de ${serial}."
    fi
    sleep 2
  done

  "${ADB_BIN}" -s "${serial}" shell wm dismiss-keyguard >/dev/null 2>&1 || true
  "${ADB_BIN}" -s "${serial}" shell input keyevent 82 >/dev/null 2>&1 || true
  log "Emulador ${serial} listo (sys.boot_completed=1)."
}

listar_emuladores_conectados() {
  "${ADB_BIN}" devices 2>/dev/null | awk '/^emulator-[0-9]+[[:space:]]/{print $1}'
}

arrancar_emulador() {
  if ! "${EMULATOR_BIN}" -list-avds | tr -d '\r' | grep -Fxq "${AVD_NAME}"; then
    log "AVD ${AVD_NAME} no existe; creandolo con ${SYSTEM_IMAGE}..."
    echo "no" | "${AVDMANAGER_BIN}" create avd -n "${AVD_NAME}" -k "${SYSTEM_IMAGE}" -d pixel --force \
      || die "No se pudo crear el AVD ${AVD_NAME}."
  else
    log "AVD ${AVD_NAME} encontrado."
  fi

  local previos
  previos="$(listar_emuladores_conectados || true)"
  if [[ -n "${previos}" ]]; then
    die "Ya hay un emulador corriendo (${previos}). Cierralo antes de ejecutar emulator-check.sh."
  fi

  local emu_log="${LOCK_DIR}/emulator.log"
  log "Arrancando emulador ${AVD_NAME} sin ventana..."
  "${EMULATOR_BIN}" -avd "${AVD_NAME}" -no-window -no-audio -no-boot-anim -no-snapshot-load -no-snapshot-save >"${emu_log}" 2>&1 &
  EMU_PID=$!
  EMU_STARTED=1

  local timeout_detect="${TIMEOUT_EMU_DETECT_SEC}"
  local inicio
  inicio="$(date +%s)"
  while true; do
    if ! kill -0 "${EMU_PID}" 2>/dev/null; then
      cat "${emu_log}" >&2 || true
      die "El proceso del emulador termino inesperadamente al arrancar."
    fi
    EMU_SERIAL="$(listar_emuladores_conectados | head -n1 || true)"
    if [[ -n "${EMU_SERIAL}" ]]; then
      break
    fi
    if (( "$(date +%s)" - inicio >= timeout_detect )); then
      cat "${emu_log}" >&2 || true
      die "No se detecto dispositivo emulator-* en adb tras ${timeout_detect}s."
    fi
    sleep 2
  done

  esperar_boot_emulador "${EMU_SERIAL}"
  rm -f "${emu_log}"
}

consultar_estado_debug_app() {
  local salida
  salida="$(adb_emu shell am broadcast -a "${DEBUG_STATUS_ACTION}" -n "${DEBUG_STATUS_RECEIVER}" 2>&1)"
  "${PYTHON_BIN}" -c '
import re, sys, json
text = sys.argv[1]
m = re.search(r"data=\"(.*)\"", text, re.S)
if not m:
    print("ERROR_PARSE:" + text, file=sys.stderr)
    sys.exit(1)
raw = m.group(1).replace(chr(92) + chr(34), chr(34))
data = json.loads(raw)
print(json.dumps(data))
' "${salida}"
}

leer_campo_json() {
  local json_str="$1"
  local campo="$2"
  "${PYTHON_BIN}" -c '
import json, sys
data = json.loads(sys.argv[1])
val = data[sys.argv[2]]
if isinstance(val, bool):
    print("true" if val else "false")
else:
    print(val)
' "${json_str}" "${campo}"
}

contar_notificaciones_shell_activas() {
  local lista
  lista="$(adb_emu shell cmd notification list 2>/dev/null | tr -d '\r' || true)"
  if [[ -z "${lista}" ]]; then
    echo "0"
    return 0
  fi
  printf '%s\n' "${lista}" | grep -c '|com\.android\.shell|' || true
}

verificar_keepalive_en_dumpsys() {
  local pkg="$1"
  local out
  out="$(adb_emu shell dumpsys activity services "${pkg}" 2>/dev/null | tr -d '\r' || true)"
  if printf '%s\n' "${out}" | grep -q "KeepaliveService" && printf '%s\n' "${out}" | grep -q "isForeground=true"; then
    return 0
  fi
  return 1
}

simular_rafaga() {
  local prefijo="$1"
  local cantidad="$2"
  local base_monto="$3"
  local i monto remitente codigo tag texto
  for ((i = 1; i <= cantidad; i++)); do
    monto="$(printf '%d.%02d' $((base_monto + (i % 90))) $(( (i * 17) % 100 )))"
    remitente="Cliente ${prefijo} ${i}*"
    codigo="$(printf '%03d' $(( (i * 73 + 100) % 900 + 100 )))"
    texto="${remitente} te envió un pago por S/ ${monto}. El cód. de seguridad es: ${codigo}"
    tag="sim-${prefijo}-${i}-$(date +%s)"
    bash "${ROOT_DIR}/scripts/simular-pago.sh" \
      -s "${EMU_SERIAL}" \
      -t "Confirmación de Pago" \
      -m "${texto}" \
      -b "${texto}" \
      --tag "${tag}" >/dev/null
  done
}

verificar_pagos_servidor() {
  local esperado_total="$1"
  local salida
  salida="$("${PYTHON_BIN}" -c '
from decimal import Decimal, InvalidOperation
import json, re, sys, urllib.request

base_url = sys.argv[1]
token = sys.argv[2]
esperado = int(sys.argv[3])

desde = 0
todos = []
while True:
    req = urllib.request.Request(
        f"{base_url}/v1/pagos?desde={desde}&limite=100",
        headers={"Authorization": f"Bearer {token}", "Accept": "application/json"}
    )
    with urllib.request.urlopen(req, timeout=10) as resp:
        if resp.status != 200:
            raise RuntimeError(f"HTTP {resp.status}")
        page = json.loads(resp.read().decode("utf-8"))
    pagos = page["pagos"]
    todos.extend(pagos)
    if not page["hay_mas"]:
        break
    sig = page["siguiente"]
    if sig <= desde:
        raise RuntimeError(f"Cursor no avanzo: desde={desde}, siguiente={sig}")
    desde = sig

if len(todos) != esperado:
    raise RuntimeError(f"Total en servidor={len(todos)}, esperado={esperado}")

claves = set()
for idx, p in enumerate(todos, start=1):
    seq = p["seq"]
    clave = p["clave"]
    if seq != idx:
        raise RuntimeError(f"Seq no contiguo: esperado {idx}, obtenido {seq}")
    if clave in claves:
        raise RuntimeError(f"Clave duplicada: {clave}")
    claves.add(clave)
    remitente = p.get("remitente")
    monto = p.get("monto")
    texto_crudo = p.get("texto_crudo") or ""
    if not remitente:
        raise RuntimeError(f"Pago seq={seq} llego sin remitente: {remitente!r}")
    if not monto or not re.fullmatch(r"\d+\.\d{2}", monto):
        raise RuntimeError(f"Pago seq={seq} llego con monto invalido: {monto!r}")
    if "Confirmación de Pago" not in texto_crudo:
        raise RuntimeError(f"Pago seq={seq} sin titulo UTF-8 intacto en texto_crudo: {texto_crudo!r}")
    m_cod = re.search(r"te envió un pago por S/ ([0-9]+(?:\.[0-9]{1,2})?)\. El cód\. de seguridad es: ([0-9]{3})$", texto_crudo)
    m_otra = re.search(r"Yape!\s+.+?\s+te envió un pago por S/ ([0-9,]+(?:\.[0-9]{1,2})?)$", texto_crudo)
    if m_cod:
        if not remitente.endswith("*"):
            raise RuntimeError(f"Pago con codigo seq={seq} sin asterisco en remitente: {remitente!r}")
        if f"{remitente} te envió un pago por S/ " not in texto_crudo:
            raise RuntimeError(f"Pago seq={seq} con remitente o frase UTF-8 alterada: {texto_crudo!r}")
        monto_raw = m_cod.group(1)
    elif m_otra:
        if f"Yape! {remitente} te envió un pago por S/ " not in texto_crudo:
            raise RuntimeError(f"Pago otra billetera seq={seq} con remitente o frase UTF-8 alterada: {texto_crudo!r}")
        monto_raw = m_otra.group(1).replace(",", "")
    else:
        raise RuntimeError(f"Pago seq={seq} con formato desconocido en texto_crudo: {texto_crudo!r}")
    try:
        monto_dec = Decimal(monto)
        monto_crudo_dec = Decimal(monto_raw).quantize(Decimal("0.01"))
    except (InvalidOperation, ValueError) as exc:
        raise RuntimeError(f"Pago seq={seq} monto no parseable: {monto!r} / {monto_raw!r}") from exc
    if monto_dec <= 0 or monto_dec != monto_crudo_dec:
        raise RuntimeError(f"Pago seq={seq} monto={monto} no coincide con texto_crudo={monto_raw}")

print(f"OK total={len(todos)} seq=1..{esperado} sin_duplicados=true formatos_y_utf8=ok")
' "${SERVER_HOST_URL}" "${TOKEN_LECTURA}" "${esperado_total}")"
  echo "${salida}"
}

esperar_publicacion_completa() {
  local esperado_total="$1"
  local timeout_sec="$2"
  local inicio
  inicio="$(date +%s)"

  while true; do
    local estado_json pend pub notif_shell
    estado_json="$(consultar_estado_debug_app)"
    pend="$(leer_campo_json "${estado_json}" pendientes)"
    pub="$(leer_campo_json "${estado_json}" publicados)"
    notif_shell="$(contar_notificaciones_shell_activas)"

    if [[ "${pend}" == "0" && "${pub}" -eq "${esperado_total}" && "${notif_shell}" == "0" ]]; then
      if verificar_pagos_servidor "${esperado_total}" >/dev/null 2>&1; then
        log "Publicacion sincronizada: Room(pend=0, pub=${pub}), notif_shell=0."
        return 0
      fi
    fi

    if (( "$(date +%s)" - inicio >= timeout_sec )); then
      log "Ultimo estado app: ${estado_json}, notif_shell=${notif_shell}"
      verificar_pagos_servidor "${esperado_total}" || true
      die "Timeout (${timeout_sec}s) esperando publicacion de ${esperado_total} pagos."
    fi
    sleep 3
  done
}

esperar_guardado_local() {
  local esperado_pendientes="$1"
  local esperado_total="$2"
  local timeout_sec="$3"
  local exigir_pendientes="${4:-true}"
  local inicio
  inicio="$(date +%s)"

  while true; do
    local estado_json pend pub tot notif_shell
    estado_json="$(consultar_estado_debug_app)"
    pend="$(leer_campo_json "${estado_json}" pendientes)"
    pub="$(leer_campo_json "${estado_json}" publicados)"
    tot="$(leer_campo_json "${estado_json}" total)"
    notif_shell="$(contar_notificaciones_shell_activas)"

    if [[ "${tot}" -eq "${esperado_total}" && "${notif_shell}" == "0" ]]; then
      if [[ "${exigir_pendientes}" != "true" || "${pend}" -eq "${esperado_pendientes}" ]]; then
        log "Guardado local confirmado: Room(pend=${pend}, pub=${pub}, total=${tot}), notif_shell=0."
        return 0
      fi
    fi

    if (( "$(date +%s)" - inicio >= timeout_sec )); then
      die "Timeout (${timeout_sec}s) esperando guardado local: estado=${estado_json}, notif_shell=${notif_shell}"
    fi
    sleep 2
  done
}

medir_mediana_pss_kb() {
  local pkg="$1"
  local muestras=()
  local i out pss_kb

  for ((i = 1; i <= MEM_SAMPLES; i++)); do
    out="$(adb_emu shell dumpsys meminfo "${pkg}" 2>/dev/null | tr -d '\r')"
    pss_kb="$("${PYTHON_BIN}" -c '
import re, sys
txt = sys.argv[1]
m = re.search(r"TOTAL\s+PSS:\s*([0-9]+)", txt)
if not m:
    sys.exit(1)
print(m.group(1))
' "${out}")" || die "No se pudo leer TOTAL PSS de dumpsys meminfo ${pkg}."
    muestras+=("${pss_kb}")
    log "Muestra memoria ${i}/${MEM_SAMPLES} (${pkg}): ${pss_kb} KB ($(awk "BEGIN {printf \"%.2f\", ${pss_kb}/1024}") MB)" >&2
    if (( i < MEM_SAMPLES )); then
      sleep "${MEM_INTERVAL_SEC}"
    fi
  done

  "${PYTHON_BIN}" -c '
import statistics, sys
vals = sorted(int(x) for x in sys.argv[1:])
print(int(statistics.median(vals)))
' "${muestras[@]}"
}

# ==================== INICIO DE LA EJECUCION ====================

adquirir_candado

# 1. AVD y arranque
log "=== Paso 1: AVD ${AVD_NAME} y arranque ==="
set_paso_actual RES_AVD
arrancar_emulador
marcar_paso_ok RES_AVD

# 2. Servidor de desarrollo y limpieza de datos
log "=== Paso 2: Servidor de desarrollo y limpieza de BD ==="
set_paso_actual RES_SERVER
TOKEN_APP="$(leer_token_compose TOKEN_APP)" || die "No se pudo leer TOKEN_APP de ${COMPOSE_FILE}"
TOKEN_LECTURA="$(leer_token_compose TOKEN_LECTURA)" || die "No se pudo leer TOKEN_LECTURA de ${COMPOSE_FILE}"

SERVER_STARTED=1
SERVER_NO_BUILD=0
if ! bash "${ROOT_DIR}/scripts/run-compose-dev.sh" up; then
  SERVER_NO_BUILD=1
  log "ADVERTENCIA: run-compose-dev.sh up fallo; usando respaldo con imagen local (--no-build), sin reconstruir." >&2
  "${DOCKER_BIN}" compose -f "${COMPOSE_FILE_DOCKER}" up -d --no-build --wait
fi

for _ in $(seq 1 "${TIMEOUT_SERVER_SEC}"); do
  if curl -fsS "${SERVER_HOST_URL}/health" >/dev/null 2>&1; then
    break
  fi
  sleep 1
done
curl -fsS "${SERVER_HOST_URL}/health" >/dev/null || die "GET /health no respondio 200."

"${DOCKER_BIN}" compose -f "${COMPOSE_FILE_DOCKER}" exec -T postgres \
  psql -U lectoryape -d lectoryape -c "TRUNCATE TABLE pagos, dispositivos; UPDATE pagos_secuencia SET ultimo = 0 WHERE id = 1;" >/dev/null
verificar_pagos_servidor 0 >/dev/null
if [[ "${SERVER_NO_BUILD}" -eq 1 ]]; then
  RES_SERVER="OK (imagen local, sin reconstruir)"
  CURRENT_STEP_VAR=""
else
  marcar_paso_ok RES_SERVER
fi

# 3. Compilar e instalar APK debug, permisos, config y foreground service
log "=== Paso 3: Build debug, permisos y configuracion ==="
set_paso_actual RES_INSTALACION
(cd "${ROOT_DIR}/android" && ./gradlew assembleDebug)
APK_DEBUG="${ROOT_DIR}/android/app/build/outputs/apk/debug/app-debug.apk"
[[ -f "${APK_DEBUG}" ]] || die "No se encontro ${APK_DEBUG}"

adb_emu uninstall "${PKG_DEBUG}" >/dev/null 2>&1 || true
adb_emu uninstall "${PKG_RELEASE}" >/dev/null 2>&1 || true
adb_emu install -r "$(to_native_path "${APK_DEBUG}")" >/dev/null

adb_emu shell pm grant "${PKG_DEBUG}" android.permission.POST_NOTIFICATIONS
adb_emu shell cmd notification allow_listener "${PKG_DEBUG}/${LISTENER_REL}"

adb_emu shell am start -W -n "${DEBUG_CONFIG_ACTIVITY}" \
  --es server_url "${SERVER_EMU_URL}" \
  --es token_app "${TOKEN_APP}" \
  --ez start_keepalive true >/dev/null

INIT_OK=0
ESTADO_INIT=""
init_inicio="$(date +%s)"
while true; do
  ESTADO_INIT="$(consultar_estado_debug_app 2>/dev/null || true)"
  if [[ -n "${ESTADO_INIT}" ]] \
    && [[ "$(leer_campo_json "${ESTADO_INIT}" keepalive_corriendo 2>/dev/null || echo false)" == "true" ]] \
    && [[ "$(leer_campo_json "${ESTADO_INIT}" listener_conectado 2>/dev/null || echo false)" == "true" ]] \
    && [[ "$(leer_campo_json "${ESTADO_INIT}" permiso_notificaciones 2>/dev/null || echo false)" == "true" ]] \
    && verificar_keepalive_en_dumpsys "${PKG_DEBUG}"; then
    INIT_OK=1
    break
  fi
  if (( "$(date +%s)" - init_inicio >= TIMEOUT_INIT_APP_SEC )); then
    break
  fi
  sleep 1
done
[[ "${INIT_OK}" -eq 1 ]] || die "App debug no quedo lista tras ${TIMEOUT_INIT_APP_SEC}s: ${ESTADO_INIT}"
DEVICE_ID="$(leer_campo_json "${ESTADO_INIT}" device_id)"
marcar_paso_ok RES_INSTALACION
log "App debug lista (device_id=${DEVICE_ID})."

# 4. Resumen de grupo (ranker_group / FLAG_GROUP_SUMMARY) no genera pago
TOTAL_ESPERADO=0
log "=== Paso 4: Verificar que el resumen de grupo no genera pago ==="
set_paso_actual RES_RESUMEN_GRUPO
adb_emu shell cmd notification disallow_listener "${PKG_DEBUG}/${LISTENER_REL}"
disconn_inicio="$(date +%s)"
while true; do
  ESTADO_DISC="$(consultar_estado_debug_app 2>/dev/null || true)"
  if [[ -n "${ESTADO_DISC}" ]] && [[ "$(leer_campo_json "${ESTADO_DISC}" listener_conectado 2>/dev/null || echo true)" == "false" ]]; then
    break
  fi
  if (( "$(date +%s)" - disconn_inicio >= TIMEOUT_INIT_APP_SEC )); then
    die "Listener no se desconecto para prueba de resumen de grupo."
  fi
  sleep 1
done

simular_rafaga "grupo" 4 50

RANKER_OK=0
LIST_NOTIF=""
ranker_inicio="$(date +%s)"
while true; do
  LIST_NOTIF="$(adb_emu shell cmd notification list 2>/dev/null | tr -d '\r' || true)"
  if printf '%s\n' "${LIST_NOTIF}" | grep -q "ranker_group"; then
    RANKER_OK=1
    break
  fi
  if (( "$(date +%s)" - ranker_inicio >= TIMEOUT_LOCAL_SEC )); then
    break
  fi
  sleep 1
done
[[ "${RANKER_OK}" -eq 1 ]] || die "Android no genero el resumen de grupo ranker_group con 4 notificaciones. Lista: ${LIST_NOTIF}"

adb_emu shell cmd notification allow_listener "${PKG_DEBUG}/${LISTENER_REL}"
reconn_inicio="$(date +%s)"
while true; do
  ESTADO_RECONN="$(consultar_estado_debug_app 2>/dev/null || true)"
  if [[ -n "${ESTADO_RECONN}" ]] && [[ "$(leer_campo_json "${ESTADO_RECONN}" listener_conectado 2>/dev/null || echo false)" == "true" ]]; then
    break
  fi
  if (( "$(date +%s)" - reconn_inicio >= TIMEOUT_INIT_APP_SEC )); then
    die "Listener no se reconecto tras prueba de resumen de grupo."
  fi
  sleep 1
done

TOTAL_ESPERADO=$((TOTAL_ESPERADO + 4))
esperar_publicacion_completa "${TOTAL_ESPERADO}" "${TIMEOUT_SYNC_SEC}"
log "Verificacion servidor post-resumen-grupo (4 pagos, 0 de ranker_group): $(verificar_pagos_servidor "${TOTAL_ESPERADO}")"
marcar_paso_ok RES_RESUMEN_GRUPO

# 4a. Pago desde otra billetera (YAPE_PAGO_OTRA_BILLETERA_V1)
log "=== Paso 4a: Pago desde otra billetera ==="
set_paso_actual RES_OTRA_BILLETERA
OTRA_TAG="sim-otra-billetera-$(date +%s)"
bash "${ROOT_DIR}/scripts/simular-pago.sh" \
  -s "${EMU_SERIAL}" \
  --tipo otra-billetera \
  --tag "${OTRA_TAG}" >/dev/null
TOTAL_ESPERADO=$((TOTAL_ESPERADO + 1))
esperar_publicacion_completa "${TOTAL_ESPERADO}" "${TIMEOUT_SYNC_SEC}"
"${PYTHON_BIN}" -c '
import json, sys, urllib.request
base_url, token, seq_esperado = sys.argv[1], sys.argv[2], int(sys.argv[3])
req = urllib.request.Request(
    f"{base_url}/v1/pagos?desde={seq_esperado - 1}&limite=10",
    headers={"Authorization": f"Bearer {token}", "Accept": "application/json"}
)
with urllib.request.urlopen(req, timeout=10) as resp:
    page = json.loads(resp.read().decode("utf-8"))
pagos = page["pagos"]
assert len(pagos) == 1, f"Se esperaba 1 pago, llegaron {len(pagos)}"
p = pagos[0]
seq_act = p["seq"]
rem = p["remitente"]
mon = p["monto"]
assert seq_act == seq_esperado, f"seq={seq_act}, esperado={seq_esperado}"
assert rem == "MARTA SOFIA RIOS CALLE", f"remitente={rem!r}"
assert mon == "19.50", f"monto={mon!r}"
print(f"OK otra billetera seq={seq_act} remitente={rem} monto={mon}")
' "${SERVER_HOST_URL}" "${TOKEN_LECTURA}" "${TOTAL_ESPERADO}"
marcar_paso_ok RES_OTRA_BILLETERA

# 4b. Rafaga
log "=== Paso 4b: Rafaga de ${N_RAFAGA} pagos ==="
set_paso_actual RES_RAFAGA
simular_rafaga "rafaga" "${N_RAFAGA}" 10
TOTAL_ESPERADO=$((TOTAL_ESPERADO + N_RAFAGA))
esperar_publicacion_completa "${TOTAL_ESPERADO}" "${TIMEOUT_RAFAGA_SEC}"
log "Verificacion servidor post-rafaga: $(verificar_pagos_servidor "${TOTAL_ESPERADO}")"
marcar_paso_ok RES_RAFAGA

# 5. Reinicio con pagos pendientes
log "=== Paso 5: Reinicio (adb reboot) con ${K_REINICIO} pagos pendientes ==="
set_paso_actual RES_REINICIO
adb_emu shell cmd connectivity airplane-mode enable
sleep 3
simular_rafaga "reboot" "${K_REINICIO}" 110
TOTAL_ESPERADO=$((TOTAL_ESPERADO + K_REINICIO))
esperar_guardado_local "${K_REINICIO}" "${TOTAL_ESPERADO}" "${TIMEOUT_LOCAL_SEC}"

log "Ejecutando adb reboot..."
adb_emu reboot
esperar_boot_emulador "${EMU_SERIAL}"

BOOT_CHECK_OK=0
reboot_inicio="$(date +%s)"
while true; do
  if verificar_keepalive_en_dumpsys "${PKG_DEBUG}"; then
    ESTADO_REBOOT="$(consultar_estado_debug_app 2>/dev/null || true)"
    if [[ -n "${ESTADO_REBOOT}" ]] && [[ "$(leer_campo_json "${ESTADO_REBOOT}" keepalive_corriendo 2>/dev/null || echo false)" == "true" ]]; then
      BOOT_CHECK_OK=1
      break
    fi
  fi
  if (( "$(date +%s)" - reboot_inicio >= TIMEOUT_REBOOT_SVC_SEC )); then
    break
  fi
  sleep 2
done
[[ "${BOOT_CHECK_OK}" -eq 1 ]] || die "KeepaliveService no arranco automaticamente tras BOOT_COMPLETED."
log "KeepaliveService y listener recuperados tras reboot."

adb_emu shell cmd connectivity airplane-mode disable
esperar_publicacion_completa "${TOTAL_ESPERADO}" "${TIMEOUT_SYNC_SEC}"
log "Verificacion servidor post-reinicio: $(verificar_pagos_servidor "${TOTAL_ESPERADO}")"
marcar_paso_ok RES_REINICIO

# 6. Falta de red (modo avion)
log "=== Paso 6: Falta de red (${M_SIN_RED} pagos en modo avion) ==="
set_paso_actual RES_SIN_RED
adb_emu shell cmd connectivity airplane-mode enable
sleep 3
simular_rafaga "sinred" "${M_SIN_RED}" 210
TOTAL_ESPERADO=$((TOTAL_ESPERADO + M_SIN_RED))
esperar_guardado_local "${M_SIN_RED}" "${TOTAL_ESPERADO}" "${TIMEOUT_LOCAL_SEC}"

adb_emu shell cmd connectivity airplane-mode disable
esperar_publicacion_completa "${TOTAL_ESPERADO}" "${TIMEOUT_SYNC_SEC}"
log "Verificacion servidor post-modo-avion: $(verificar_pagos_servidor "${TOTAL_ESPERADO}")"
marcar_paso_ok RES_SIN_RED

# 7. Doze
log "=== Paso 7: Doze (force-idle con ${K_DOZE} pagos) ==="
set_paso_actual RES_DOZE
adb_emu shell dumpsys battery unplug
adb_emu shell input keyevent 223 >/dev/null 2>&1 || true
adb_emu shell dumpsys deviceidle force-idle >/dev/null
DOZE_STATE="$(adb_emu shell dumpsys deviceidle get deep 2>/dev/null | tr -d '\r[:space:]' || true)"
log "Estado Doze actual: ${DOZE_STATE}"

simular_rafaga "doze" "${K_DOZE}" 310
TOTAL_ESPERADO=$((TOTAL_ESPERADO + K_DOZE))
esperar_guardado_local "${K_DOZE}" "${TOTAL_ESPERADO}" "${TIMEOUT_LOCAL_SEC}" false

adb_emu shell dumpsys deviceidle unforce >/dev/null
adb_emu shell dumpsys deviceidle step >/dev/null || true
adb_emu shell dumpsys battery reset >/dev/null || true
adb_emu shell input keyevent 224 >/dev/null 2>&1 || true

esperar_publicacion_completa "${TOTAL_ESPERADO}" "${TIMEOUT_SYNC_SEC}"
log "Verificacion servidor post-Doze: $(verificar_pagos_servidor "${TOTAL_ESPERADO}")"
marcar_paso_ok RES_DOZE

# Verificar latido en GET /v1/estado y consistencia final estricta
log "Verificando dispositivo en linea en GET /v1/estado y consistencia final..."
set_paso_actual RES_LATIDO
LATIDO_OK=0
latido_inicio="$(date +%s)"
while true; do
  ESTADO_SRV="$(curl -fsS -H "Authorization: Bearer ${TOKEN_LECTURA}" "${SERVER_HOST_URL}/v1/estado")"
  if "${PYTHON_BIN}" -c '
import json, sys
st = json.loads(sys.argv[1])
dev_id = sys.argv[2]
esperado_total = int(sys.argv[3])
devs = [d for d in st["dispositivos"] if d["device_id"] == dev_id]
if not devs:
    sys.exit(1)
d = devs[0]
en_linea = d["en_linea"]
permiso = d["permiso_notificaciones"]
pend = d["pendientes"]
ultimo = d["ultimo_latido_en"]
ultimo_seq = st["ultimo_seq"]
assert en_linea is True, f"en_linea={en_linea}"
assert permiso is True, f"permiso={permiso}"
assert pend == 0, f"pendientes={pend}"
assert ultimo_seq == esperado_total, f"ultimo_seq={ultimo_seq}, esperado={esperado_total}"
print(f"OK device_id={dev_id} en_linea=True ultimo_seq={ultimo_seq} ultimo_latido={ultimo}")
' "${ESTADO_SRV}" "${DEVICE_ID}" "${TOTAL_ESPERADO}"; then
    LATIDO_OK=1
    break
  fi
  if (( "$(date +%s)" - latido_inicio >= TIMEOUT_LATIDO_SEC )); then
    break
  fi
  sleep 3
done
[[ "${LATIDO_OK}" -eq 1 ]] || die "El dispositivo ${DEVICE_ID} no figura en linea o sin consistencia final en GET /v1/estado."

ESTADO_FINAL_ROOM="$(consultar_estado_debug_app)"
PEND_FINAL="$(leer_campo_json "${ESTADO_FINAL_ROOM}" pendientes)"
PUB_FINAL="$(leer_campo_json "${ESTADO_FINAL_ROOM}" publicados)"
TOT_FINAL="$(leer_campo_json "${ESTADO_FINAL_ROOM}" total)"
[[ "${PEND_FINAL}" -eq 0 && "${PUB_FINAL}" -eq "${TOTAL_ESPERADO}" && "${TOT_FINAL}" -eq "${TOTAL_ESPERADO}" ]] \
  || die "Estado final de Room inconsistente: ${ESTADO_FINAL_ROOM} (esperado=${TOTAL_ESPERADO})"
log "Consistencia final estricta: Room(pendientes=0, publicados=${PUB_FINAL}, total=${TOT_FINAL}), $(verificar_pagos_servidor "${TOTAL_ESPERADO}")"
marcar_paso_ok RES_LATIDO

# 7b. Promocion de Yape (NO_ES_PAGO): 0 pagos nuevos y la notificacion sigue visible
log "=== Paso 7b: Verificar que promocion (NO_ES_PAGO) no genera pago y sigue visible ==="
set_paso_actual RES_PROMOCION
PROMO_TAG="sim-promocion-$(date +%s)"
bash "${ROOT_DIR}/scripts/simular-pago.sh" \
  -s "${EMU_SERIAL}" \
  --tipo promocion \
  --tag "${PROMO_TAG}"
sleep 3
LIST_PROMO="$(adb_emu shell cmd notification list 2>/dev/null | tr -d '\r' || true)"
printf '%s\n' "${LIST_PROMO}" | grep -q "${PROMO_TAG}" \
  || die "La notificacion promocional (${PROMO_TAG}) fue cancelada y debia seguir visible. Lista: ${LIST_PROMO}"
ESTADO_PROMO="$(consultar_estado_debug_app)"
TOT_PROMO="$(leer_campo_json "${ESTADO_PROMO}" total)"
PEND_PROMO="$(leer_campo_json "${ESTADO_PROMO}" pendientes)"
[[ "${TOT_PROMO}" -eq "${TOTAL_ESPERADO}" && "${PEND_PROMO}" -eq 0 ]] \
  || die "La promocion altero Room: ${ESTADO_PROMO} (esperado total=${TOTAL_ESPERADO})"
log "Promocion verificada (0 pagos nuevos, notificacion visible): $(verificar_pagos_servidor "${TOTAL_ESPERADO}")"
marcar_paso_ok RES_PROMOCION

# 8. Memoria (debug y opcionalmente release firmado)
log "=== Paso 8: Medicion de memoria TOTAL PSS (debug) ==="
set_paso_actual RES_MEM_DEBUG
adb_emu shell am start -W -n "${PKG_DEBUG}/com.dylanvillacorta.lectoryape.ui.VisorEventosActivity" >/dev/null
sleep 2
adb_emu shell input keyevent 3
log "UI cerrada con HOME; esperando ${MEM_WAIT_SEC}s para estabilizacion..."
sleep "${MEM_WAIT_SEC}"

PSS_DEBUG_MEDIANA_KB="$(medir_mediana_pss_kb "${PKG_DEBUG}")"
log "Mediana TOTAL PSS debug: ${PSS_DEBUG_MEDIANA_KB} KB (limite: ${PSS_LIMIT_KB} KB)"
if [[ "${MEM_DECIDE_RELEASE}" -eq 1 ]]; then
  log "Medicion debug INFORMATIVA (decide el APK de release): ${PSS_DEBUG_MEDIANA_KB} KB"
  marcar_paso_ok RES_MEM_DEBUG
  RES_MEM_DEBUG="INFORMATIVO"
else
  if (( PSS_DEBUG_MEDIANA_KB > PSS_LIMIT_KB )); then
    die "TOTAL PSS debug (${PSS_DEBUG_MEDIANA_KB} KB) supera el limite de 50 MB (${PSS_LIMIT_KB} KB)."
  fi
  marcar_paso_ok RES_MEM_DEBUG
fi

if [[ "${MEM_DECIDE_RELEASE}" -eq 1 ]]; then
  log "=== Paso 8b: Medicion de memoria TOTAL PSS (release firmado) ==="
  set_paso_actual RES_MEM_RELEASE
  (cd "${ROOT_DIR}/android" && ./gradlew assembleRelease)
  APK_RELEASE="${ROOT_DIR}/android/app/build/outputs/apk/release/app-release.apk"
  [[ -f "${APK_RELEASE}" ]] || die "No se encontro ${APK_RELEASE}"

  adb_emu uninstall "${PKG_DEBUG}" >/dev/null 2>&1 || true
  adb_emu uninstall "${PKG_RELEASE}" >/dev/null 2>&1 || true
  adb_emu install -r "$(to_native_path "${APK_RELEASE}")" >/dev/null
  adb_emu shell pm grant "${PKG_RELEASE}" android.permission.POST_NOTIFICATIONS
  adb_emu shell cmd notification allow_listener "${PKG_RELEASE}/${LISTENER_REL}"
  adb_emu shell am start -W -n "${PKG_RELEASE}/com.dylanvillacorta.lectoryape.ui.VisorEventosActivity" >/dev/null
  sleep 2
  adb_emu shell input keyevent 3
  log "UI release cerrada con HOME; esperando ${MEM_WAIT_SEC}s para estabilizacion..."
  sleep "${MEM_WAIT_SEC}"

  PSS_RELEASE_MEDIANA_KB="$(medir_mediana_pss_kb "${PKG_RELEASE}")"
  log "Mediana TOTAL PSS release: ${PSS_RELEASE_MEDIANA_KB} KB (limite: ${PSS_LIMIT_KB} KB)"
  if (( PSS_RELEASE_MEDIANA_KB > PSS_LIMIT_KB )); then
    die "TOTAL PSS release (${PSS_RELEASE_MEDIANA_KB} KB) supera el limite de 50 MB (${PSS_LIMIT_KB} KB)."
  fi
  marcar_paso_ok RES_MEM_RELEASE
else
  log "Variables LECTORYAPE_KEYSTORE_* no definidas; se omite medicion sobre APK release."
fi

log "Todas las pruebas de emulator-check.sh finalizaron en OK."
