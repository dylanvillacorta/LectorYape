# Backlog — LectorYape v0.1.0

Backlog planificado del primer release. Al completarse todos los ítems se prepara `release/v0.1.0` sin preguntar
([AGENTS.md](../AGENTS.md) §3). Cada ítem se marca `[x]` en la misma rama que lo implementa. Especificación:
[ARQUITECTURA.md](ARQUITECTURA.md).

Leyenda: **Dep.** = ítems que deben estar integrados antes; **Par.** = puede ir en paralelo con. Máximo 3 worktrees
activos; los archivos compartidos de AGENTS.md §6 obligan a secuenciar.

## Fundaciones

- [x] **B00 — AGENTS.md.** Reglas de agentes del repositorio.
- [x] **B01 — Documentación de planificación.** `docs/ARQUITECTURA.md`, `docs/DEPENDENCIAS.md`, este backlog y
  `CLAUDE.md`.
- [x] **B02 — Contrato OpenAPI.** `contracts/openapi/openapi.yaml` (OpenAPI 3.0.3) con `GET /health`,
  `POST /v1/pagos`, `POST /v1/latidos`, `GET /v1/pagos` y `GET /v1/estado` según ARQUITECTURA §4; esquemas de
  petición y respuesta, `securitySchemes` para los dos tokens, errores RFC 7807, `operationId` y tags en cada
  operación. Dep.: B01.
- [x] **B03 — Scaffolding del servidor.** `server/go.mod` (Go 1.26.0), dependencias aprobadas, `oapi-codegen.yaml`,
  `scripts/generate-contracts.sh`, código generado, `cmd/server`, `internal/shared` (config con validación de
  variables, database con `WithTx`, middleware de auth por token y de validación OpenAPI, migrate con goose embebido,
  response RFC 7807), `GET /health` funcionando, prueba de contrato, `server/Dockerfile` (no-root, healthcheck),
  `deploy/compose.dev.yml` (backend 30620, Postgres 30621), `scripts/run-compose-dev.sh` y `scripts/verify-docker.sh`.
  Dep.: B02. Par.: B04.
- [x] **B04 — Scaffolding Android.** Proyecto Gradle en `android/` (wrapper, `libs.versions.toml` con versiones
  exactas, JDK 21), `applicationId` `com.dylanvillacorta.lectoryape` (debug `.debug`), `minSdk 26`, archivo `VERSION`
  en la raíz leído por Gradle (`versionName`, `versionCode = X*10000 + Y*100 + Z`), firma de release por variables de
  entorno, Gradle Managed Device `api33`, paquetes vacíos de ARQUITECTURA §3.2, actividad de configuración mínima y
  `docs/DEPENDENCIAS.md` completado con las versiones. Dep.: B01. Par.: B03.

## Servidor

- [x] **B05 — Persistencia de pagos.** Esquema ent de `pagos` y `pagos_secuencia`, migración goose generada con Atlas
  (`scripts/db-migrate-diff.sh`), `POST /v1/pagos` con la inserción serializada de ARQUITECTURA §4.5,
  `GET /v1/pagos` con cursor, y las tres pruebas obligatorias de concurrencia y sin huecos, más pruebas de API con
  `httptest` bien y mal formadas. Dep.: B03.
- [x] **B06 — Latidos y estado.** Esquema `dispositivos`, `POST /v1/latidos` (upsert), `GET /v1/estado` con
  `en_linea`, `ultimo_seq` y umbral configurable, separación de tokens (`403` cruzado) y pruebas de API. Dep.: B05
  (comparten migraciones).

## App Android

- [x] **B07 — Etapa 1: demo de lectura.** `NotificationListenerService` que registra en Logcat todo lo que llega del
  paquete de Yape (configurable) y, en debug, de `com.android.shell`: paquete, `key`, `id`, `postTime`, título, texto,
  `EXTRA_BIG_TEXT` y todos los `extras`. Script o comando para simular pagos en el emulador. **Validación manual del
  usuario en el equipo real** (ARQUITECTURA §7): pago real con pantalla bloqueada y registro del paquete y formato.
  Dep.: B04.
- [x] **B08 — Etapa 2: demo de limpieza.** `getActiveNotifications()` y `cancelNotification(key)` solo para las de
  Yape ya procesadas; nunca `cancelAllNotifications()`; no tocar otras apps. Prueba instrumentada en el emulador.
  Dep.: B07.
- [x] **B09 — Mantener vivo el servicio.** Servicio en primer plano con notificación fija, `requestRebind`,
  `BOOT_COMPLETED`, solicitud de exención de batería. Dep.: B07. Par.: B08 solo si no comparten
  `AndroidManifest.xml` (lo comparten: en secuencia).
- [x] **B10 — Etapa 3: persistencia local.** Room con la tabla de ARQUITECTURA §3.5, clave de idempotencia §3.4,
  flujo guardar → confirmar → cancelar, red de seguridad en `onListenerConnected`, esquema exportado y prueba de
  migración base, y parser de remitente y monto con pruebas unitarias. Dep.: B08.
- [x] **B11 — Etapa 4: publicador.** Cliente `net` según el contrato, WorkManager con red y backoff, marcado
  `publicado` solo con `201`/`200`, manejo de `4xx`. Pruebas unitarias del cliente y del worker. Dep.: B10 y B05.
- [x] **B12 — Latido desde la app.** Bucle de 5 minutos en el servicio en primer plano con `POST /v1/latidos`.
  Dep.: B09, B11 y B06.
- [x] **B13 — Interfaz.** Pantalla de configuración (URL, token cifrado con Keystore, «Probar conexión», estado de
  permisos) y visor de eventos con `RecyclerView` desde Room. Dep.: B10. Par.: B11 si no comparten archivos.
- [x] **B14 — Limpieza local diaria.** WorkManager periódico que borra `publicado` con más de 1 día; nunca
  `pendiente`. Dep.: B11.

## Entrega

- [x] **B15 — CI y scripts de release.** `.github/workflows/docker.yml` (verificación Go, build QEMU y Buildx
  `linux/amd64` y `linux/arm64`, sin publicar en PRs, publicación en GHCR privado solo con tag `vX.Y.Z`, tags `X.Y.Z`,
  `X.Y`, `latest` y `<sha-corto>`), `.github/workflows/android.yml` (lint, test y build sin firmar),
  `deploy/docker-compose.yml` de producción (solo el servidor, sin puertos en host, secretos por entorno),
  `scripts/bump-compose-tag.sh` y `scripts/pg-dump.sh`. Dep.: B03 y B04.
- [x] **B16 — Prueba de resistencia.** `scripts/emulator-check.sh`: crea y arranca el AVD `lectoryape-api33`, instala
  el APK, simula ráfagas de pagos, prueba reinicio, Doze y falta de red sin pérdidas ni duplicados, y mide el TOTAL PSS
  en reposo (50 MB o menos). Dep.: B12, B13 y B14.
- [x] **B17 — Inspector de notificaciones (Etapa 1).** Módulo Gradle separado `android/inspector` (`LectorYape
  Inspector`, sin permisos de red) que captura todas las notificaciones de todas las apps con todos sus extras y
  `publicVersion` en un archivo JSON Lines interno (rotación 5000 registros / 20 MB), con visor, exportación
  (`ACTION_CREATE_DOCUMENT`), compartido y borrado. Dep.: B04.
- [x] **B18 — Ajuste al formato real de Yape y catálogo de esquemas.** Módulo compartido `android/esquemas`
  (`EsquemaNotificacion`, `CatalogoEsquemas`, `ReconocedorNotificaciones`) con el esquema validado
  `YAPE_PAGO_CON_CODIGO_V1` (`Confirmación de Pago`, `<Remitente*> te envió un pago por S/ <monto>. El cód. de seguridad es: <NNN>`),
  integración en `ProcesadorPagoRoom` y `YapeNotificationListenerService`, registro del id de esquema o
  `PAQUETE_SIN_ESQUEMA` en Logcat, filtro de resúmenes de grupo (`FLAG_GROUP_SUMMARY`) y notificaciones vacías sin
  guardar ni cancelar, `scripts/simular-pago.sh`, `scripts/emulator-check.sh` y `docs/ARQUITECTURA.md`. Dep.: B17.
- [x] **B19 — Inspector v0.2.0: reconocimiento con el catálogo de esquemas.** Versión propia en
  `android/inspector/VERSION` (`0.2.0`), integración de `:esquemas` (`ReconocedorNotificaciones`, `CatalogoEsquemas`) en
  captura (`POSTED`, `ACTIVA_AL_CONECTAR`) y lectura en memoria de registros antiguos, etiquetas accesibles y colores por
  categoría en la lista, filtros (`Todas`, `Solo Yape`, `Solo sin esquema`), contadores por categoría de Yape, bloque de
  resumen en `DetailActivity`, `<queries>` (`MAIN`/`LAUNCHER`) para `app_name` en Android 11+, pruebas unitarias y
  verificación en emulador. Dep.: B18.
- [x] **B20 — Esquema de pagos desde otra billetera y descarte de promociones.** Nuevo esquema
  `YAPE_PAGO_OTRA_BILLETERA_V1` (`Confirmación de Pago`, `Yape! <NOMBRE> te envió un pago por S/ <monto>`) en
  `CatalogoEsquemas`, categoría `NO_ES_PAGO` en `ReconocedorNotificaciones` para notificaciones de Yape cuyo título no es
  `Confirmación de Pago` (ignoradas en `ProcesadorPagoRoom` sin guardar ni cancelar), actualización de `:inspector` a
  `0.3.0` con re-evaluación en memoria de `PAQUETE_SIN_ESQUEMA` de versiones anteriores, `scripts/simular-pago.sh`,
  `scripts/emulator-check.sh` y `docs/ARQUITECTURA.md`. Dep.: B19.

## Ajustes previos al release

- [x] **B21 — Contrato y servidor.** D1 (clave SHA-512 de 128 hex y validación en `POST /v1/pagos`, comparación de tokens
  con SHA-512 + `crypto/subtle`), D3 (lado servidor: `codigo` y `esquema` en `POST /v1/pagos`, `GET /v1/pagos` y tabla
  `pagos`), D5 (cabecera `Cache-Control: no-store` en todas las respuestas); contrato OpenAPI, migración goose generada
  con Atlas, pruebas de API y de integración. Dep.: B20. Par.: B22.
- [x] **B22 — Guía de permisos y avisos en la app.** D7 (comprobación al abrir y en cada `onResume`, avisos arriba en
  Configuración con botones «Ver guía» y «Abrir ajustes», manual corto para Android 13 y notificación fija del servicio
  en primer plano con «Falta activar …»). Dep.: B20. Par.: B21.
- [x] **B23 — App: SHA-512, HTTPS estricto, Room v2, visor naranja y limpieza a 10 días.** D1 (clave SHA-512 en
  `IdempotenciaPagos`), D2 (`network_security_config` en release y debug), D3 (Room v2, migración 1 a 2 con
  `MigrationTestHelper` y envío de `codigo` y `esquema` según el contrato), D4 (resaltado naranja «Warning no manejado»
  y texto crudo en visor para `PAQUETE_SIN_ESQUEMA`), D6 (limpieza local a los 10 días). Dep.: B21 y B22 (comparten
  `ui`, recursos y `AndroidManifest`).

Al completar B23, actualizar `release/v0.1.0` (PR #1) desde `develop` según `AGENTS.md` secciones 3 y 8 y presentar la
Puerta de producción (G1).

## v0.2.0

- [x] **B24 — App: retraso de 10 s al borrar notificación, envío inmediato y filtros del visor.** Retraso de 10 s antes de cancelar la notificación de Yape tras guardar en Room, publicación expedita e inmediata en WorkManager (`setExpedited` + `getForegroundInfo`) y filtros `Hoy`, `Ayer` y `Rango` (fecha y hora con minutos) con cantidad y suma en soles en el visor. Dep.: ninguna. Par.: B25.
- [x] **B25 — Servidor: stream SSE en tiempo real.** `GET /v1/pagos/stream` con Server-Sent Events (`Last-Event-ID` igual a `seq`), despertar por Postgres `LISTEN`/`NOTIFY` con respaldo cada 15 s y límite configurable por `MAX_STREAMS_SSE` (por defecto 50). Dep.: ninguna. Par.: B24.

## v0.3.0

- [x] **B26 — App: visor de eventos como pantalla principal.** `VisorEventosActivity` pasa a ser `LAUNCHER` con botón «Configuración» y aviso compacto de una línea cuando falta configuración o permisos; `ConfigActivity` pasa a pantalla secundaria (sin botón «Ver pagos capturados» y con vuelta al visor al retroceder si se abrió desde la notificación del servicio). Dep.: ninguna. Par.: ninguna.

## v0.4.0

- [x] **B27 — App: retraso configurable al borrar notificación de Yape.** Valor en segundos (`0–300`, por defecto `10`, `0` = inmediato) guardado en `ConfiguracionLocal`, leído al programar cada cancelación en el listener (sin reiniciar el servicio) y sección dedicada en `ConfigActivity` con presets (`Inmediato`, `5 s`, `10 s`, `30 s`, `60 s`) y campo numérico con «Aplicar». Dep.: ninguna. Par.: ninguna.
- [x] **B28 — Esquemas: aceptar caracteres sustituidos en el remitente.** Soporte en `:esquemas` para caracteres sustituidos en nombres de remitente (por ejemplo `MU#OZ` por `MUÑOZ`). Dep.: ninguna. Par.: ninguna.
- [x] **B29 — App: modo diagnóstico integrado y eliminación de `:inspector`.** Fusión del inspector de notificaciones dentro de `:app` como Modo diagnóstico apagado por defecto en `ConfigActivity` (`ConfiguracionLocal`), captura de notificaciones de Yape (`POSTED`, `ACTIVA_AL_CONECTAR`, `REMOVED`) antes de limpiar/cancelar en `YapeNotificationListenerService`, almacenamiento JSONL UTF-8 con tope de 5 MB y rotación atómica, pantalla `DiagnosticoActivity` con filtros (`Todas`, `Reconocidas`, `Sin esquema`), detalle, borrado y «Exportar y compartir» (`MediaStore` en API 29+ y `DiagnosticoFileProvider` de solo lectura), título principal `LectorYape` y eliminación completa de `android/inspector`. Dep.: ninguna. Par.: ninguna.
- [x] **B30 — App: abrir el visor de pagos al tocar la notificación fija.** Cambio del `PendingIntent` de `KeepaliveService` para abrir siempre `VisorEventosActivity` (con y sin requisitos faltantes, conservando `FLAG_IMMUTABLE`, `FLAG_ACTIVITY_NEW_TASK` y `FLAG_ACTIVITY_CLEAR_TOP`), actualización de `docs/ARQUITECTURA.md` y pruebas en `KeepaliveServiceTest`. Dep.: ninguna. Par.: ninguna.
