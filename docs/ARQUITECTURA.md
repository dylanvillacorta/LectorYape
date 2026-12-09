# Arquitectura — LectorYape

Especificación funcional y técnica del producto. Reglas de trabajo, puertas y verificación: [AGENTS.md](../AGENTS.md).
Contrato de la API: [contracts/openapi/openapi.yaml](../contracts/openapi/openapi.yaml), que manda sobre la sección 4 de
este documento en cuanto exista. Dependencias aprobadas: [DEPENDENCIAS.md](DEPENDENCIAS.md). Orden de trabajo:
[BACKLOG.md](BACKLOG.md).

## 1. Objetivo y alcance

App Android de uso interno (instalación directa del APK, un solo equipo con Android 13, casi stock y con poca RAM) que
lee las notificaciones de pago de Yape, guarda cada pago en local, lo publica sin duplicados a un servidor propio y
limpia las notificaciones ya procesadas para que Yape vuelva a sonar. El servidor expone los pagos y el estado del
lector a otros servicios (el primero, el sistema de ventas) por HTTP de consulta y streaming en tiempo real mediante
Server-Sent Events (SSE).

Fuera de alcance hoy: Play Store, varios equipos (el diseño ya incluye `device_id` para permitirlo), webhooks,
WebSocket, brokers de mensajes y cualquier lógica de ventas o conciliación (vive en el sistema de ventas).

## 2. Componentes

```
Teléfono (Android 13)                     Servidor (Docker)                       Consumidores
┌──────────────────────┐   HTTPS   ┌───────┐  HTTP   ┌──────────────────┐   ┌───────────────────────┐
│ LectorYape           │ ────────> │ nginx │ ──────> │ lectoryape-server│ <─│ Sistema de ventas     │
│ listener → Room      │  token    │ (TLS) │  red    │ Go               │   │ GET /v1/pagos?desde=  │
│ WorkManager → envío  │  app      └───────┘ interna └────────┬─────────┘   │ GET /v1/estado        │
│ servicio → latido    │                                      │             │ (token de lectura)    │
└──────────────────────┘                                      ▼             └───────────────────────┘
                                                      Postgres externo
```

- **nginx** termina TLS, solo expone el puerto 443, redirige 80 a 443 y envía `Strict-Transport-Security`. Es lo único
  expuesto a Internet; el servidor Go sigue escuchando HTTP solo en la red interna.
- **Postgres** es externo; el servidor lo recibe por `DATABASE_URL`.

## 3. App Android

### 3.1 Stack y presupuesto

Kotlin 2.x, Views XML del framework, Room, WorkManager, kotlinx-coroutines, OkHttp y kotlinx-serialization (detalle en
[DEPENDENCIAS.md](DEPENDENCIAS.md)). `applicationId` `com.dylanvillacorta.lectoryape` (debug: `.debug`), `minSdk 26`,
probado sobre API 33.

Presupuesto de memoria: **TOTAL PSS de 50 MB o menos** con la app en reposo y la UI cerrada, medido en el emulador en
cada release. Con la UI abierta puede subir; al cerrarla se libera.

### 3.2 Módulos y paquetes

Módulos Gradle en `android/`:

| Módulo | Tipo | Responsabilidad |
| :--- | :--- | :--- |
| `:app` | Aplicación (`com.dylanvillacorta.lectoryape`) | Servicio lector de pagos, persistencia Room, publicador, latidos y UI |
| `:esquemas` | Biblioteca (`com.dylanvillacorta.lectoryape.esquemas`) | Catálogo versionado de esquemas de notificación y reconocedor compartido entre `:app` e `:inspector` |
| `:inspector` | Aplicación (`com.dylanvillacorta.lectoryape.inspector`) | App de diagnóstico sin permisos de red para capturar notificaciones reales en JSON Lines |

Paquetes de `:app`:

| Paquete | Responsabilidad | Puede usar |
| :--- | :--- | :--- |
| `keepalive` | Servicio en primer plano con notificación fija, `requestRebind`, receptor de `BOOT_COMPLETED`, solicitud de exención de batería | `data`, `sync` |
| `listener` | `NotificationListenerService`: filtra Yape, reconoce esquemas, guarda y cancela | `data`, `:esquemas` |
| `data` | Room: entidades, DAO, base, migraciones; configuración (URL, token, `device_id`) | — |
| `sync` | WorkManager: publicador y limpieza diaria; bucle de latido que corre dentro del servicio en primer plano | `data`, `net` |
| `net` | Cliente HTTP escrito a mano según el contrato (OkHttp + kotlinx-serialization) | — |
| `ui` | Formulario de configuración y visor de eventos | `data` (solo lectura y configuración) |

`ui` nunca importa `listener` ni `net`.

### 3.3 Flujo por notificación

1. Llega una notificación a `onNotificationPosted`.
2. Si el paquete no es el de Yape, se ignora sin tocarla (WhatsApp y cualquier otra app quedan intactas). En la build
   de debug también se acepta `com.android.shell`, para simular pagos con `adb shell cmd notification post`.
3. Se ignoran sin guardar, sin cancelar y sin tocar las notificaciones de resumen de grupo (`FLAG_GROUP_SUMMARY`, como
   el `ranker_group` automático de Android) y las notificaciones sin título, texto ni `EXTRA_BIG_TEXT`, registrando
   `OMITIDA` en Logcat.
4. Se extraen `key`, `id`, `postTime`, título, texto, texto expandido (`EXTRA_BIG_TEXT`) y el texto crudo completo; se
   intenta obtener remitente y monto (si no se puede, quedan nulos y el texto crudo se guarda igual).
5. Se calcula la clave de idempotencia (3.4) y se inserta en Room con estado `pendiente`. Si la clave ya existe, se
   considera guardada.
6. **Solo tras confirmar el guardado** se encola el publicador de inmediato (3.6).
7. Después se programa la llamada a `cancelNotification(key)` con un retraso configurable en `ConfiguracionLocal` (por defecto **10 segundos**, rango **0 a 300 segundos**; `0` cancela en cuanto se confirma el guardado) sin bloquear el hilo del listener (cada notificación lee el valor vigente al programarse y tiene su propio temporizador) para que la notificación y el sonido de Yape sigan visibles y audibles en el local. Nunca `cancelAllNotifications()`: podría borrar una notificación que llega en ese instante. Si la notificación ya fue retirada antes de cumplirse el retraso o el servicio se destruye antes de tiempo, la cancelación pendiente se descarta sin error.

Red de seguridad: en `onListenerConnected` se recorre `getActiveNotifications()` y se procesa lo acumulado con el
mismo flujo (incluyendo el filtro de resúmenes de grupo); la clave evita duplicados.

### 3.4 Identificador y clave de idempotencia

- La `key` de Android **no** es única en el tiempo: la app que publica elige el ID y puede reutilizarlo.
- El hash del texto **no** sirve: pagos iguales (mismo nombre y monto) generan el mismo texto.
- `postTime` es un timestamp en milisegundos desde 1970.
- **Clave:** `SHA-512(device_id + "|" + key + "|" + postTime)` en hexadecimal minúsculas (128 caracteres). Se genera
  una sola vez al guardar y nunca cambia. Es el identificador del yape de punta a punta: teléfono, servidor y sistema
  de ventas.
- `device_id`: UUID aleatorio generado en el primer arranque y guardado en la configuración. No se regenera.
- Las fechas se muestran convertidas a la zona `America/Lima`; se transmiten en ISO 8601 con zona.

### 3.5 Persistencia local (Room)

Tabla `pagos` (Room versión 2): `clave` (PRIMARY KEY), `notif_key`, `post_time`, `remitente`, `monto` (texto decimal,
p. ej. `"25.00"`), `codigo` (texto, nulo si el esquema no lo trae), `esquema` (texto no nulo:
`YAPE_PAGO_CON_CODIGO_V1`, `YAPE_PAGO_OTRA_BILLETERA_V1` o `PAQUETE_SIN_ESQUEMA`), `texto_crudo`, `estado` (`pendiente` |
`publicado`), `guardado_en`, `publicado_en`, `seq_servidor`.

- El esquema se exporta a `android/app/schemas/`. Cada cambio lleva migración y prueba con `MigrationTestHelper`; la
  migración de versión 1 a 2 asigna `PAQUETE_SIN_ESQUEMA` a las filas existentes y se verifica con `MigrationTestHelper`.
  Prohibido `fallbackToDestructiveMigration`.
- **Limpieza local:** WorkManager periódico diario que borra los `publicado` con más de 10 días. Los `pendiente` nunca se
  borran.

### 3.6 Publicador

- WorkManager con restricción de red conectada, envío expedito (`setExpedited` con `RUN_AS_NON_EXPEDITED_WORK_REQUEST`) y backoff exponencial.
- Toma los `pendiente` en orden de `post_time` y los envía de a uno con `POST /v1/pagos`.
- Marca `publicado` (con `seq_servidor`) **solo** si el servidor responde `201` o `200`. Ante error de red o `5xx`,
  reintenta con la misma clave. Ante `4xx`, deja el pago `pendiente`, lo muestra en el visor y no reintenta en bucle
  hasta el siguiente ciclo.

### 3.7 Latido

- Lo envía el servicio en primer plano cada **5 minutos** (WorkManager tiene un mínimo de 15 min) con
  `POST /v1/latidos`: `device_id`, versión de la app, número de pendientes y si el permiso de acceso a notificaciones
  sigue activo.
- Un fallo de latido no se reintenta: el siguiente lo sustituye.

### 3.8 Mantener vivo el servicio

- El sistema enlaza y reconecta el `NotificationListenerService` mientras el permiso esté activo.
- Servicio en primer plano con notificación fija.
- `requestRebind()` en `onListenerDisconnected`.
- Receptor de `BOOT_COMPLETED` que arranca el servicio en primer plano tras reiniciar.
- Pedir al usuario la exención de optimización de batería desde la UI.
- Opcional, fuera de alcance hoy: modo kiosco o MDM.

### 3.9 Interfaz

Dos pantallas con Views XML, sin AppCompat ni Material:

- **Visor de eventos (pantalla principal / `LAUNCHER`):** barra superior con botón **Configuración** (abre la pantalla secundaria de Configuración) y título. Debajo, un aviso compacto de una sola línea («Falta configurar: toca para abrir Configuración») visible solo cuando falta algún requisito para capturar o publicar pagos; al tocarlo abre Configuración y si todo está bien permanece oculto (`GONE`). Luego la barra de filtros **Hoy** (por defecto), **Ayer** y **Rango** (fecha y hora con minutos en formato 24 h) calculados en zona `America/Lima` según `post_time`. Muestra el periodo aplicado, un resumen con la cantidad de pagos y la suma de montos en soles (indicando si hay pagos sin monto), un texto breve de ayuda sobre la retención local de 10 días de pagos ya publicados, y la lista (`RecyclerView`) de pagos del periodo, más recientes primero, actualizándose sola desde Room. Los pagos con esquema `PAQUETE_SIN_ESQUEMA` se resaltan en naranja con la etiqueta «Warning no manejado» y muestran el texto crudo.
- **Configuración (pantalla secundaria):** accesible desde el botón **Configuración** del visor o desde la notificación fija del servicio en primer plano (si se abre desde la notificación sin visor en la pila, al volver atrás abre el visor). Contiene URL del servidor (debe empezar por `https://` en release; `network_security_config` fija
  `cleartextTrafficPermitted="false"` para todo el tráfico en release, y en debug solo permite `http://` hacia
  `10.0.2.2` y `localhost` para el emulador), token de la app, botón «Probar conexión» (`GET /health` y un latido),
  sección «Borrar notificación de Yape después de» (valor actual, presets `Inmediato`, `5 s`, `10 s`, `30 s`, `60 s`
  y campo numérico `0–300` con botón «Aplicar» guardado de forma independiente),
  estado del permiso de notificaciones y de la exención de batería con accesos a los ajustes del sistema.

#### Guía de permisos y avisos

- Al abrirse la app y en cada `onResume`, comprueba: acceso a notificaciones (incluido el paso de Android 13 «Permitir
  ajustes restringidos» en Información de la app, necesario para APK instalados a mano), permiso `POST_NOTIFICATIONS`,
  exención de optimización de batería, listener conectado y servicio en primer plano activo, y configuración de servidor
  completa (URL y token).
- En la pantalla de Configuración muestra arriba una lista de avisos con lo que falta; cada aviso tiene un botón «Ver
  guía» que abre un manual corto con los pasos para Android 13 y un botón «Abrir ajustes» que lleva a la pantalla del
  sistema correspondiente.
- La notificación fija del servicio en primer plano cambia su texto a «Falta activar …» seguido de lo que falta y, al
  tocarla, abre la pantalla de Configuración.

El token se guarda cifrado con una clave AES-GCM del Android Keystore (framework, sin dependencias).

## 4. Servidor

### 4.1 Stack y capas

Go 1.26.0, chi, ent, pgx, goose, oapi-codegen y kin-openapi (detalle en [DEPENDENCIAS.md](DEPENDENCIAS.md)).

```
server/
├── cmd/server/            # arranque: config, migraciones, router
├── ent/schema/            # esquemas ent (fuente de las migraciones Atlas)
├── internal/
│   ├── generated/api/     # generado por oapi-codegen desde el contrato (no se edita)
│   ├── pagos/             # handlers y servicio de pagos
│   ├── latidos/           # handlers y servicio de latidos y estado
│   └── shared/            # config, database (WithTx), middleware (auth, validación OpenAPI), migrate, response
└── migrations/            # SQL versionado de goose, embebido con //go:embed
```

- **API First:** el contrato cambia antes que el código. Las peticiones se validan contra el contrato con kin-openapi
  antes de llegar a los handlers.
- **Migraciones:** goose las aplica al arrancar; Atlas genera los SQL nuevos desde `ent/schema`
  (`scripts/db-migrate-diff.sh`).
- **Errores:** `application/problem+json` (RFC 7807) con `type`, `title`, `status` y `detail`, uniforme en todos los
  endpoints.

### 4.2 Autenticación

Dos tokens estáticos, distintos, de al menos 32 bytes aleatorios, recibidos por variables de entorno y comparados
calculando `SHA-512` de ambos y comparando los resúmenes en tiempo constante (`crypto/subtle`). Nunca se registran en
logs.

| Token | Variable | Lo usa | Permite |
| :--- | :--- | :--- | :--- |
| App | `TOKEN_APP` | El teléfono | `POST /v1/pagos`, `POST /v1/latidos` |
| Lectura | `TOKEN_LECTURA` | Sistema de ventas y otros consumidores | `GET /v1/pagos`, `GET /v1/pagos/stream`, `GET /v1/estado` |

Un token de un tipo en un endpoint del otro responde `403`. Sin token o token inválido: `401`.

### 4.3 Endpoints

| Método y ruta | Token | Respuestas |
| :--- | :--- | :--- |
| `GET /health` | ninguno | `200 {"status":"ok"}` si el proceso y la conexión a Postgres responden; `503` si no |
| `POST /v1/pagos` | app | `201` nuevo, `200` duplicado, ambos con `{"seq":N,"duplicado":bool}`; `400`, `401`, `403` |
| `POST /v1/latidos` | app | `204`; `400`, `401`, `403` |
| `GET /v1/pagos?desde=<seq>&limite=<n>` | lectura | `200 {"pagos":[...],"siguiente":N,"hay_mas":bool}`; `400`, `401`, `403` |
| `GET /v1/pagos/stream?desde=<seq>` | lectura | `200 text/event-stream` (SSE en vivo); `400`, `401`, `403`, `503` |
| `GET /v1/estado` | lectura | `200` (4.6); `401`, `403` |

Todas las respuestas del servidor (incluidas `/health` y los errores RFC 7807) llevan la cabecera
`Cache-Control: no-store`.

Cuerpo de `POST /v1/pagos`: `clave` (128 hex), `device_id` (UUID), `notif_key`, `post_time` (ms), `pagado_en`
(ISO 8601), `remitente` (opcional), `monto` (decimal en texto con 2 decimales, opcional, mayor que 0 si viene),
`codigo` (opcional, exactamente 3 dígitos), `esquema` (obligatorio, enum `YAPE_PAGO_CON_CODIGO_V1` |
`YAPE_PAGO_OTRA_BILLETERA_V1` | `PAQUETE_SIN_ESQUEMA`), `texto_crudo`. El servidor valida el patrón de 128 hex y
recalcula la clave a partir de `device_id`, `notif_key` y `post_time` del cuerpo; si no coincide responde `400`. Si la
clave ya existe, responde `200` con el `seq` existente sin insertar otra fila ni modificar nada. `GET /v1/pagos`
devuelve también `codigo` y `esquema`.

Parámetros de `GET /v1/pagos`: `desde` entero ≥ 0 (por defecto 0), `limite` entero 1–100 (por defecto 100).

**Tiempo real (`GET /v1/pagos/stream`, SSE):**

- Acepta `desde` (entero ≥ 0, por defecto `0`) o la cabecera `Last-Event-ID` (entero ≥ 0); si vienen ambos, prevalece
  `Last-Event-ID`.
- Al conectar, envía `retry: 3000`, luego emite todos los pagos con `seq > cursor` paginando internamente de a 100, y
  después queda escuchando en vivo. Cada pago se emite con `id: <seq>`, `event: pago` y `data: <JSON de Pago>` (mismo
  esquema que un elemento de `GET /v1/pagos`), haciendo flush tras cada evento.
- **Mecanismo `LISTEN`/`NOTIFY`:** dentro de la misma transacción de inserción de un pago nuevo en `POST /v1/pagos`
  (nunca en duplicados), el servidor ejecuta `pg_notify('pagos_nuevos', '<seq>')`. Un único oyente por proceso con
  conexión dedicada (`pgx`) y reconexión con backoff exponencial reparte la señal a los streams abiertos; al despertar,
  cada stream consulta la base con `seq > cursor ORDER BY seq` (nunca emite desde memoria ni desde la carga de
  `NOTIFY`), preservando la invariante de secuencia sin saltos (4.5) y funcionando entre varias réplicas.
- **Respaldo y keepalive:** cada stream consulta la base cada 15 s por si se pierde una notificación, y envía un
  comentario `: ping` cada 20 s. Extiende el plazo de escritura por evento/keepalive mediante `http.ResponseController`
  para que el `WriteTimeout` de `http.Server` (15 s) no corte el stream sin quitarlo a los demás endpoints.
- **Cabeceras y cierre:** `Content-Type: text/event-stream`, `Cache-Control: no-store`, `X-Accel-Buffering: no`. Se
  cierra limpiamente cuando el cliente cancela o al apagar el servidor. Limite configurable de streams simultáneos
  (`MAX_STREAMS_SSE`, por defecto `50`; al superarlo responde `503` con error RFC 7807).

### 4.4 Modelo de datos

```sql
CREATE TABLE pagos_secuencia (
  id     SMALLINT PRIMARY KEY CHECK (id = 1),
  ultimo BIGINT   NOT NULL
);
INSERT INTO pagos_secuencia (id, ultimo) VALUES (1, 0);

CREATE TABLE pagos (
  seq             BIGINT        PRIMARY KEY,
  idempotency_key TEXT          NOT NULL UNIQUE,
  device_id       TEXT          NOT NULL,
  notif_key       TEXT          NOT NULL,
  post_time       BIGINT        NOT NULL,
  remitente       TEXT,
  monto           NUMERIC(12,2),
  codigo          TEXT,
  esquema         TEXT          NOT NULL DEFAULT 'PAQUETE_SIN_ESQUEMA',
  pagado_en       TIMESTAMPTZ   NOT NULL,
  recibido_en     TIMESTAMPTZ   NOT NULL DEFAULT now(),
  texto_crudo     TEXT          NOT NULL
);

CREATE TABLE dispositivos (
  device_id              TEXT        PRIMARY KEY,
  ultimo_latido_en       TIMESTAMPTZ NOT NULL,
  version_app            TEXT        NOT NULL,
  pendientes             INTEGER     NOT NULL,
  permiso_notificaciones BOOLEAN     NOT NULL
);
```

Los pagos no se borran nunca en el servidor. `dispositivos` guarda solo el último latido de cada equipo (upsert), sin
historial.

### 4.5 Secuencia sin saltos (invariante de diseño)

**Invariante:** cuando un consumidor ve un pago con `seq = N`, todos los pagos con `seq < N` ya están confirmados y
visibles, y no hay huecos. Por eso un consumidor que avanza su cursor nunca se salta un pago.

Una `SEQUENCE`/`BIGSERIAL` **no** cumple esto: dos transacciones concurrentes pueden tomar 122 y 123, confirmar
primero la 123, y un consumidor que lee en ese instante avanzaría a 123 dejando la 122 sin leer para siempre. Por eso
está prohibido usar `SEQUENCE`, `BIGSERIAL` o `IDENTITY` para `seq`.

Inserción de un pago, siempre en **una sola transacción**:

1. `SELECT ultimo FROM pagos_secuencia WHERE id = 1 FOR UPDATE`. Bloquea la fila contador: todas las inserciones
   quedan en fila, también entre varias réplicas del servidor, porque el bloqueo está en Postgres.
2. `SELECT seq FROM pagos WHERE idempotency_key = $1`. Si existe: `COMMIT` y responder `200` con ese `seq`, sin
   consumir número.
3. `UPDATE pagos_secuencia SET ultimo = ultimo + 1 WHERE id = 1 RETURNING ultimo` → `N`.
4. `INSERT INTO pagos (seq, ...) VALUES (N, ...)`.
5. `COMMIT` y responder `201` con `N`.

Como el bloqueo se mantiene hasta el `COMMIT`, la transacción siguiente solo obtiene `N + 1` después de que `N` sea
visible. Si una transacción falla, el `ROLLBACK` devuelve el contador a su valor: no quedan huecos. Con ent se usa la
feature `sql/lock` (`ForUpdate`) o SQL directo dentro de `WithTx`.

Lectura: `SELECT ... FROM pagos WHERE seq > $desde ORDER BY seq LIMIT $limite`. `siguiente` es el último `seq`
devuelto (o `desde` si la página está vacía) y `hay_mas` indica si existe algún `seq` mayor.

**Pruebas obligatorias** (`go test`, integración contra Postgres):

- 100 inserciones concurrentes de claves distintas mientras un lector consulta en bucle: el lector observa `1..100`
  contiguos, sin huecos ni saltos, y la tabla tiene exactamente 100 filas.
- 20 inserciones concurrentes de la **misma** clave: exactamente una fila, una respuesta `201` y diecinueve `200`
  con el mismo `seq`.
- Un fallo forzado a mitad de la transacción no deja huecos: la siguiente inserción recibe el número siguiente al
  último confirmado.

### 4.6 Estado

`GET /v1/estado` responde:

```json
{
  "ultimo_seq": 122,
  "umbral_en_linea_segundos": 900,
  "dispositivos": [
    {
      "device_id": "…",
      "en_linea": true,
      "ultimo_latido_en": "2026-11-26T10:05:00-05:00",
      "version_app": "0.1.0",
      "pendientes": 0,
      "permiso_notificaciones": true
    }
  ]
}
```

`en_linea` es `true` si el último latido tiene menos de `UMBRAL_EN_LINEA` (por defecto 15 minutos, es decir, tres
latidos perdidos). El consumidor vigila al lector consultando `GET /v1/estado` por HTTP; para recibir pagos en vivo usa
`GET /v1/pagos/stream` (SSE). Un webhook o WebSocket futuro sigue fuera de alcance hoy.

### 4.7 Configuración

| Variable | Por defecto | Uso |
| :--- | :--- | :--- |
| `HTTP_ADDR` | `:8080` | Dirección de escucha dentro del contenedor |
| `DATABASE_URL` | — (obligatoria) | Conexión a Postgres |
| `TOKEN_APP` | — (obligatoria) | Token del teléfono |
| `TOKEN_LECTURA` | — (obligatoria) | Token de los consumidores |
| `UMBRAL_EN_LINEA` | `15m` | Umbral de `en_linea` |
| `MAX_STREAMS_SSE` | `50` | Máximo de streams SSE simultáneos en `GET /v1/pagos/stream` (`503` al superarlo) |

> **Requisito de `DATABASE_URL` para `LISTEN`/`NOTIFY`:** la conexión de escucha en tiempo real requiere acceso
> directo a PostgreSQL o un pooler en **modo sesión** (*session pooling*). En **modo transacción** (como PgBouncer
> en *transaction mode*), los avisos `NOTIFY` no llegan al servidor y los streams operan únicamente con el respaldo de
> consulta cada 15 s.

El servidor no arranca si falta una variable obligatoria o si los dos tokens son iguales.

## 5. Consumo desde el sistema de ventas

Guía completa para integrar un consumidor (acceso, token, endpoints, modelo, errores, ejemplos y diagrama):
[API.md](API.md). Resumen:

El consumidor no necesita saber qué está pendiente: guarda **un solo cursor** (el último `seq` procesado) y recibe o
pregunta por lo que hay después.

1. **Canal principal en tiempo real:** conectar a `GET /v1/pagos/stream` con el token de lectura y `Last-Event-ID: <cursor>`
   (o `?desde=<cursor>`). Por cada evento `pago` recibido, ejecutar en **una sola transacción** de su propia base:
   `INSERT ... ON CONFLICT (clave) DO NOTHING` y actualizar el cursor a `pago.seq`.
2. **Respaldo por consulta periódica:** ante cortes de red o si no se mantiene una conexión SSE abierta, consultar
   `GET /v1/pagos?desde=<cursor>&limite=100` (cada 5–10 segundos si no hay stream, o más espaciado como respaldo del
   stream). Una sola petición trae hasta 100 pagos completos, sin N+1.
3. En **una transacción** de su propia base: insertar los pagos de la página en su tabla de yapes, con índice único
   sobre la clave de idempotencia (`INSERT ... ON CONFLICT (clave) DO NOTHING`), y actualizar el cursor a
   `siguiente`.
4. Si `hay_mas` es `true`, pedir la siguiente página enseguida; si no, esperar al siguiente ciclo.
5. Si se cae antes del `COMMIT`, el cursor no avanzó: vuelve a pedir desde el mismo cursor (por `Last-Event-ID` o
   `desde`) y el índice único descarta lo que ya tenía. Nunca hay dos registros del mismo yape y nunca se reprocesa más
   de una página.
6. El consumidor vigila al lector consultando `GET /v1/estado` por HTTP para saber si está en línea y si va al día
   (`ultimo_seq` frente a su cursor). Webhooks y WebSocket siguen fuera de alcance.

## 6. Seguridad

- Solo HTTPS hacia fuera: nginx solo expone el puerto 443, redirige 80 a 443 y envía `Strict-Transport-Security`;
  el servidor Go sigue escuchando HTTP solo en la red interna. En Android, la build de release usa
  `network_security_config` con `cleartextTrafficPermitted="false"` para todo el tráfico además de validar URLs
  `https://`; la build de debug solo permite `http://` hacia `10.0.2.2` y `localhost` para el emulador.
- Imagen privada en GHCR; cada nodo hace `docker login ghcr.io` con un token `read:packages` que no entra al repo.
- Tokens: ver 4.2. El token de la app vive cifrado en el teléfono (3.9).
- El compose de producción no publica puertos del servidor en el host.

## 7. Validación en el equipo real (Etapa 1, manual)

Validación realizada en el teléfono de producción (Android 13) mediante `LectorYape Inspector` (B17) sobre 14 pagos
reales:

- **Paquete confirmado:** `com.bcp.innovacxion.yapeapp`.
- **Metadatos:** canal `default_notification_channel`, estilo `android.app.Notification$BigTextStyle`, flags `16`
  (`AUTO_CANCEL`), `visibility = 0`, `category` nula, `tag` nulo y sin `publicVersion`.
- **Pantalla bloqueada:** el texto llega completo y sin censura.
- **Formato exacto:**
  - `android.title`: `Confirmación de Pago`
  - `android.text` y `android.bigText` (idénticos): `<Nombre IniApellido*> te envió un pago por S/ <monto>. El cód. de seguridad es: <NNN>`
  - Ejemplos representativos (nombres inventados):
    - `Marta Rio* te envió un pago por S/ 0.1. El cód. de seguridad es: 264`
    - `Jorge Salc* te envió un pago por S/ 0.24. El cód. de seguridad es: 517`
    - `Elena Ñaup* te envió un pago por S/ 1.5. El cód. de seguridad es: 206`
    - `Hugo Álv* te envió un pago por S/ 1. El cód. de seguridad es: 353`
    - `Diego Ram* te envió un pago por S/ 10.5. El cód. de seguridad es: 356`
  - El remitente incluye el nombre y el inicio del apellido recortado por Yape con un asterisco final (`*`), y el monto
    llega con 0, 1 o 2 decimales sin ceros de relleno.
- **Resumen de grupo automático:** Android publica una notificación adicional del mismo paquete con `tag = ranker_group`,
  `id = 2147483647`, `flags = 1792` (incluye `FLAG_GROUP_SUMMARY`), sin título ni texto. No es un pago y el listener la
  ignora sin guardar ni cancelar.

Para facilitar esta validación sin depender de Logcat ni modificar `LectorYape`, el módulo `android/inspector` generó un
APK de diagnóstico separado (`LectorYape Inspector`, sin permisos de red, con versión propia en `android/inspector/VERSION`)
que captura en almacenamiento interno (JSON Lines) todas las notificaciones de todas las apps con sus metadatos, extras
completos y `publicVersion`. Desde la versión `0.2.0` (B19), el inspector integra el módulo compartido `:esquemas`
(`ReconocedorNotificaciones` y `CatalogoEsquemas`) para adjuntar el objeto `reconocimiento` en cada captura `POSTED` o
`ACTIVA_AL_CONECTAR` (y reconocer en memoria los registros previos sin reescribir el archivo), mostrar etiquetas
accesibles, colores, filtros (`Todas`, `Solo Yape`, `Solo sin esquema`), contadores por categoría y un bloque de detalle
sobre el JSON, además de declarar `<queries>` (`MAIN`/`LAUNCHER`) para resolver `app_name` en Android 11+. Desde la versión `0.3.0` (B20), muestra la categoría `NO_ES_PAGO` en gris con la etiqueta `YAPE · NO ES PAGO (promoción)` dentro de las ignoradas (excluida de `Solo sin esquema`), y re-evalúa en memoria cualquier registro antiguo cuyo `reconocimiento` falte, no tenga versión o tenga una versión distinta de la actual del inspector para aplicar el catálogo vigente sin reescribir el archivo. En la Etapa 1,
el usuario lo instaló manualmente en el teléfono, concedió acceso a notificaciones, realizó yapes reales (incluyendo con
pantalla bloqueada), exportó el archivo `.jsonl` desde la app y lo desinstaló al terminar el diagnóstico.

### Catálogo de esquemas de notificación

Cada formato de notificación validado en equipo real queda registrado en el módulo `:esquemas` (`CatalogoEsquemas`) con
un identificador versionado estable:

| ID | Paquete | Título | Formato | Ejemplo (nombre inventado) | Campos extraídos | Validado | Origen de la muestra |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `YAPE_PAGO_CON_CODIGO_V1` | `com.bcp.innovacxion.yapeapp` | `Confirmación de Pago` | `<remitente> te envió un pago por S/ <monto>[. El cód. de seguridad es: <codigo>]` | `Marta Rio* te envió un pago por S/ 0.1. El cód. de seguridad es: 264` | `remitente`, `monto` (2 decimales), `codigo` (3 dígitos, opcional) | `2026-11-30` | 14 pagos reales capturados con `LectorYape Inspector` en Android 13 |
| `YAPE_PAGO_OTRA_BILLETERA_V1` | `com.bcp.innovacxion.yapeapp` | `Confirmación de Pago` | `Yape! <remitente> te envió un pago por S/ <monto>` | `Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5` | `remitente` (nombre completo sin asterisco), `monto` (2 decimales) | `2026-12-03` | 34 pagos reales desde otra billetera capturados con `LectorYape Inspector` v0.2.0 en Android 13 |

Las notificaciones del paquete de Yape con título `Confirmación de Pago` (con o sin tilde, sin distinguir mayúsculas y
recortado) que no encajan en ningún esquema del catálogo se clasifican como `PAQUETE_SIN_ESQUEMA` y se guardan igual en
Room con `remitente` y `monto` nulos y su `texto_crudo` intacto para no perder ningún pago.

Si el título llega nulo o vacío (`null` o en blanco), el reconocedor decide de forma conservadora para no perder pagos:
intenta encajar el texto contra los esquemas del catálogo (`RECONOCIDA` si coincide) y, si no encaja, clasifica la
notificación como `PAQUETE_SIN_ESQUEMA`.

Solo un título presente y distinto de `Confirmación de Pago` (como avisos promocionales, p. ej. `Tu Claro se yapea`,
`Buen Provecho llegó a Promos`, `Envía platita y GANA`) se clasifica como `NO_ES_PAGO`: el listener la ignora igual
que `RESUMEN_DE_GRUPO` (no guarda, no publica y no cancela la notificación) y registra una línea en Logcat sin título ni
texto de la notificación.

**Procedimiento para agregar un esquema nuevo:**

1. Capturar la notificación real en el teléfono usando `LectorYape Inspector` (`.jsonl`).
2. Agregar el nuevo `EsquemaNotificacion` con un `id` en MAYÚSCULAS y versión nueva (por ejemplo `_V2` o nombre
   específico del formato) en `CatalogoEsquemas` junto con sus pruebas unitarias en `:esquemas`.
3. Documentar el esquema en la tabla de esta sección.
4. **Inmutabilidad de versiones:** un esquema nunca se edita en sitio si cambia el formato; siempre se agrega una versión
   nueva para conservar la trazabilidad de formatos anteriores.

## 8. Valores por defecto adoptados

Decisiones tomadas por el Coordinador sin consulta explícita; el usuario puede cambiarlas:

- Latido cada 5 minutos y umbral de en línea de 15 minutos.
- Páginas de hasta 100 pagos.
- Errores en formato RFC 7807.
- Clave con SHA-512 (128 hex) y `device_id` como UUID aleatorio.
- Token del teléfono cifrado con Android Keystore.
- Sin historial de latidos en el servidor.
