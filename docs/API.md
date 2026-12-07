# API de LectorYape — Guía para sistemas consumidores

Guía para conectar otro sistema (el primero, el **sistema de ventas**) a la API de LectorYape y leer los pagos de Yape
que captura el teléfono. Sirve para personas y para agentes o LLM: cada sección se entiende sola y la
[referencia rápida](#13-referencia-rápida-para-agentes-y-llm) resume todo en un bloque.

| Dato | Valor |
| :--- | :--- |
| Versión de este documento | `1.1` |
| Versión de la API | `v1` (todas las rutas empiezan por `/v1`, salvo `/health`) |
| Contrato | [`contracts/openapi/openapi.yaml`](../contracts/openapi/openapi.yaml), `info.version: 0.1.0` |
| Servidor compatible | `lectoryape-server` `0.2.0` o posterior dentro de `v1` |
| Publicación | Agrega `GET /v1/pagos/stream` (SSE en tiempo real) de forma compatible dentro de `v1`. |
| Fuente de verdad | Si este documento y el contrato no coinciden, manda el contrato (`AGENTS.md` > contrato > `docs/`). |

## Índice

1. [Qué ofrece la API](#1-qué-ofrece-la-api)
2. [Cómo fluye la información](#2-cómo-fluye-la-información)
3. [Acceso: URL y token](#3-acceso-url-y-token)
4. [Convenciones comunes](#4-convenciones-comunes)
5. [GET /v1/pagos — leer pagos por cursor](#5-get-v1pagos--leer-pagos-por-cursor)
   - [5A. GET /v1/pagos/stream — avisos en tiempo real (SSE)](#5a-get-v1pagosstream--avisos-en-tiempo-real-sse)
6. [GET /v1/estado — vigilar al lector](#6-get-v1estado--vigilar-al-lector)
7. [GET /health — salud del servidor](#7-get-health--salud-del-servidor)
8. [Modelo de un pago](#8-modelo-de-un-pago)
9. [Algoritmo de consumo recomendado](#9-algoritmo-de-consumo-recomendado)
10. [Errores y reintentos](#10-errores-y-reintentos)
11. [Casos borde y preguntas frecuentes](#11-casos-borde-y-preguntas-frecuentes)
12. [Endpoints reservados para la app](#12-endpoints-reservados-para-la-app)
13. [Referencia rápida para agentes y LLM](#13-referencia-rápida-para-agentes-y-llm)
14. [Versionado e historial](#14-versionado-e-historial)

---

## 1. Qué ofrece la API

El teléfono de la tienda lee cada notificación de pago de Yape y la envía al servidor. El servidor guarda cada pago una
sola vez y le asigna un número de secuencia `seq` (1, 2, 3, …) **contiguo y sin saltos**. Un sistema consumidor:

- **Recibe pagos al instante** con `GET /v1/pagos/stream` (Server-Sent Events) o **lee los pagos nuevos** por páginas con
  `GET /v1/pagos?desde=<cursor>`, guardando solo un número: el último `seq` que procesó.
- **Vigila al lector** con `GET /v1/estado`: si el teléfono está en línea, si tiene pagos sin enviar y si conserva el
  permiso de notificaciones.

El consumidor solo lee. No puede crear, modificar ni borrar pagos, y el servidor nunca borra un pago. La conciliación
(qué venta se pagó con qué yape) vive en el sistema consumidor, no en LectorYape.

## 2. Cómo fluye la información

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="img/api-flujo-dark.png">
  <img src="img/api-flujo.png" alt="Diagrama: la app LectorYape envía pagos con el token de app y el sistema de ventas los lee con el token de lectura, ambos por HTTPS a través del proxy TLS hacia lectoryape-server, que guarda en PostgreSQL." width="900">
</picture>

Versión interactiva y autocontenida: [`img/api-flujo.html`](img/api-flujo.html) (abrir en el navegador).

- El **proxy TLS** (nginx o Traefik, según el despliegue) es lo único expuesto a Internet y solo por el puerto 443.
- `lectoryape-server` valida el token y la petición contra el contrato antes de tocar la base de datos.
- PostgreSQL es externo al contenedor y guarda los pagos para siempre.

Secuencia completa, desde el yape hasta la venta conciliada:

```mermaid
sequenceDiagram
    autonumber
    participant Y as Yape (teléfono)
    participant A as App LectorYape
    participant S as lectoryape-server
    participant DB as PostgreSQL
    participant V as Sistema de ventas

    Y->>A: Notificación «Confirmación de Pago»
    A->>A: Guarda el pago en local (Room)
    A->>S: POST /v1/pagos (token de app)
    S->>DB: Inserta con seq = N (sin saltos, idempotente)
    S-->>A: 201 {seq: N, duplicado: false}

    loop Cada 5–10 segundos
        V->>S: GET /v1/pagos?desde=cursor&limite=100 (token de lectura)
        S->>DB: SELECT … WHERE seq > cursor ORDER BY seq
        S-->>V: 200 {pagos: [...], siguiente, hay_mas}
        V->>V: Transacción: INSERT … ON CONFLICT (clave) DO NOTHING<br/>y cursor = siguiente
        opt hay_mas = true
            V->>S: Pide la siguiente página enseguida
        end
    end

    loop Cada minuto
        V->>S: GET /v1/estado (token de lectura)
        S-->>V: 200 {ultimo_seq, dispositivos: [{en_linea, pendientes, ...}]}
        V->>V: Alerta si el lector está fuera de línea o atrasado
    end
```

## 3. Acceso: URL y token

### URL base

```
https://<dominio-de-lectoryape>
```

El dueño del sistema entrega el dominio. Solo HTTPS: el proxy redirige `http://` a `https://`, pero un cliente nunca
debe enviar el token por `http://`. En desarrollo local la URL es `http://localhost:30620` (sin TLS, solo en la máquina
del desarrollador).

### Token de lectura

La API usa **autenticación Bearer con tokens estáticos**. Hay dos tokens y cada uno abre endpoints distintos:

| Token | Variable del servidor | Quién lo usa | Abre |
| :--- | :--- | :--- | :--- |
| **Lectura** | `TOKEN_LECTURA` | Sistema de ventas y cualquier otro consumidor | `GET /v1/pagos`, `GET /v1/pagos/stream`, `GET /v1/estado` |
| App | `TOKEN_APP` | Solo el teléfono con LectorYape | `POST /v1/pagos`, `POST /v1/latidos` |

Un consumidor **solo recibe el token de lectura**. El token de app nunca sale del teléfono y del servidor.

Cómo se obtiene: el dueño del sistema decide el valor, lo carga en la variable `TOKEN_LECTURA` del servidor (Dokploy o
`.env` de `deploy/docker-compose.yml`, ver [`deploy/.env.example`](../deploy/.env.example)) y lo entrega por un canal
privado al responsable del consumidor. Reglas que el servidor exige al arrancar:

- Mínimo 32 caracteres. Recomendado: `openssl rand -hex 32` (64 caracteres hexadecimales).
- Distinto de `TOKEN_APP`: si son iguales, el servidor no arranca.

Cómo se envía, en **cada** petición:

```http
Authorization: Bearer <TOKEN_LECTURA>
```

La palabra `Bearer` no distingue mayúsculas, va separada del token por un espacio y los espacios sobrantes alrededor se
ignoran. El servidor compara los tokens en tiempo constante y nunca los escribe en sus logs.

Cuidados del lado del consumidor:

- Guardar el token como secreto (variable de entorno o gestor de secretos), nunca en el código ni en el repositorio.
- No registrarlo en logs ni mostrarlo en pantallas de administración.
- Llamar a la API **desde el backend** del sistema de ventas, nunca desde un navegador o una app de cliente.

### Rotar el token

Hoy el servidor acepta un único token de lectura a la vez, así que rotar implica un corte breve:

1. Generar el nuevo valor (`openssl rand -hex 32`).
2. Cambiar `TOKEN_LECTURA` en el servidor y reiniciarlo (redespliegue en Dokploy).
3. Actualizar el secreto en el consumidor. Mientras no lo haga, recibirá `401`: con la política de reintentos de la
   [sección 10](#10-errores-y-reintentos) no pierde nada, porque el cursor no avanza.

Rotar `TOKEN_LECTURA` no afecta al teléfono, que usa `TOKEN_APP`.

## 4. Convenciones comunes

| Tema | Regla |
| :--- | :--- |
| Formato | JSON en UTF-8 (`application/json`). Los errores usan `application/problem+json`. |
| Campos | Nombres en `snake_case` y en español (`pagado_en`, `hay_mas`). Las respuestas no traen campos fuera del contrato. |
| Fechas | Texto RFC 3339 / ISO 8601 **con zona horaria**. Pueden llegar en UTC (`2026-11-26T15:05:00Z`) o con desfase (`-05:00`): siempre interpretarlas con su zona y convertir a `America/Lima` para mostrarlas. |
| Montos | Texto decimal con exactamente 2 decimales (`"25.00"`), en soles. Leerlo como decimal exacto (`NUMERIC`, `Decimal`, `BigDecimal`), **nunca como `float`**. |
| `seq` | Entero de 64 bits mayor o igual a 1. Usar `BIGINT` / `int64` / `long`; en JavaScript cabe sin pérdida en `Number` hasta 2^53. |
| Caché | Toda respuesta lleva `Cache-Control: no-store`. No cachear respuestas en proxies ni clientes. |
| Tiempo límite | El servidor corta peticiones estándar de más de 15 s (usar 10–15 s en el cliente). En `GET /v1/pagos/stream` el stream permanece abierto y envía `: ping` cada 20 s. |
| Rutas desconocidas | `404` (ruta inexistente) y `405` (método no permitido), con cuerpo de error RFC 7807. |

## 5. GET /v1/pagos — leer pagos por cursor

Devuelve hasta `limite` pagos con `seq > desde`, en orden ascendente de `seq`.

| | |
| :--- | :--- |
| Método y ruta | `GET /v1/pagos` |
| Autenticación | `Authorization: Bearer <TOKEN_LECTURA>` |
| `operationId` | `listarPagos` |

### Parámetros de consulta

| Parámetro | Tipo | Obligatorio | Por defecto | Rango | Significado |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `desde` | entero (int64) | no | `0` | `≥ 0` | Último `seq` que el consumidor ya procesó. Devuelve pagos con `seq > desde`. |
| `limite` | entero (int32) | no | `100` | `1`–`100` | Máximo de pagos en la página. |

Un valor fuera de rango o no numérico (`desde=-1`, `limite=0`, `limite=101`, `desde=abc`) responde `400`.

### Respuesta 200

```json
{
  "pagos": [
    {
      "seq": 123,
      "clave": "eb102de417b82e6857be3878cffbd71fa9cae314f63d0027b498835af9395c6a7a6626d0ea7eab65dddf92916684968c17eca74b72c783aef929d2080b5bd145",
      "device_id": "550e8400-e29b-41d4-a716-446655440000",
      "notif_key": "0|com.bcp.innovacxion.yapeapp|1001|null|10234",
      "post_time": 1732633500000,
      "remitente": "Juan Perez",
      "monto": "25.00",
      "codigo": "482",
      "esquema": "YAPE_PAGO_CON_CODIGO_V1",
      "pagado_en": "2026-11-26T10:05:00-05:00",
      "recibido_en": "2026-11-26T10:05:02-05:00",
      "texto_crudo": "Juan Perez te envió un pago por S/ 25.00. El cód. de seguridad es: 482"
    }
  ],
  "siguiente": 123,
  "hay_mas": false
}
```

| Campo | Tipo | Significado |
| :--- | :--- | :--- |
| `pagos` | arreglo de [Pago](#8-modelo-de-un-pago) | Pagos de la página, ordenados por `seq` ascendente. Puede venir vacío. |
| `siguiente` | entero | Nuevo cursor: el último `seq` de la página, o el mismo `desde` si la página vino vacía. |
| `hay_mas` | booleano | `true` si hay pagos con `seq` mayor que `siguiente`: pedir la siguiente página enseguida. |

### Errores

`400` (parámetros inválidos), `401` (sin token o token inválido), `403` (se usó el token de app). Detalle en la
[sección 10](#10-errores-y-reintentos).

### Ejemplo

```bash
curl -sS "https://<dominio-de-lectoryape>/v1/pagos?desde=0&limite=100" \
  -H "Authorization: Bearer $TOKEN_LECTURA"
```

### 5A. GET /v1/pagos/stream — avisos en tiempo real (SSE)

Mantiene una conexión abierta (`text/event-stream`) para entregar cada pago nuevo en el instante en que el servidor lo
confirma, sin esperar al siguiente ciclo de polling.

| | |
| :--- | :--- |
| Método y ruta | `GET /v1/pagos/stream` |
| Autenticación | `Authorization: Bearer <TOKEN_LECTURA>` |
| `operationId` | `streamPagos` |
| Cabeceras de respuesta | `Content-Type: text/event-stream`, `Cache-Control: no-store`, `X-Accel-Buffering: no` |

#### Cursor de inicio y reconexión

| Origen | Tipo | Por defecto | Significado |
| :--- | :--- | :--- | :--- |
| Parámetro `desde` (query) | entero `≥ 0` | `0` | Último `seq` procesado. Emite pagos con `seq > cursor`. |
| Cabecera `Last-Event-ID` | entero `≥ 0` | — | Cursor estándar de reconexión SSE. **Si vienen ambos, prevalece `Last-Event-ID`.** |

Al conectar, el servidor emite primero todos los pagos pendientes con `seq > cursor` (paginando internamente de a 100
desde la base de datos) y luego queda escuchando en vivo.

#### Formato de eventos

```text
retry: 3000

id: 123
event: pago
data: {"seq":123,"clave":"eb102d...","device_id":"550e8400-e29b-41d4-a716-446655440000","notif_key":"0|com.bcp.innovacxion.yapeapp|1001|null|10234","post_time":1732633500000,"remitente":"Juan Perez","monto":"25.00","codigo":"482","esquema":"YAPE_PAGO_CON_CODIGO_V1","pagado_en":"2026-11-26T10:05:00-05:00","recibido_en":"2026-11-26T10:05:02-05:00","texto_crudo":"Juan Perez te envió un pago por S/ 25.00. El cód. de seguridad es: 482"}

: ping
```

- `retry: 3000`: indica al cliente que espere 3 segundos antes de reconectar si la conexión se corta.
- `id`: el `seq` del pago. Un cliente SSE estándar lo reenvía automáticamente en `Last-Event-ID` al reconectar.
- `event`: siempre `pago`.
- `data`: JSON del pago con el mismo esquema de [un elemento de `GET /v1/pagos`](#8-modelo-de-un-pago).
- `: ping`: comentario de keepalive cada **20 segundos** de inactividad (no es un evento de negocio; ignorarlo).

#### Errores

- `400`: `desde` o `Last-Event-ID` negativo o no numérico.
- `401`: falta token o es inválido.
- `403`: se usó `TOKEN_APP` en lugar de `TOKEN_LECTURA`.
- `503`: se superó el límite de streams simultáneos del servidor (por defecto 50). Reintentar con backoff o usar `GET /v1/pagos`.
- **Error transitorio de base de datos durante un stream activo**: como la respuesta `200 text/event-stream` ya fue iniciada, si ocurre un fallo al consultar PostgreSQL mientras el stream está abierto, el servidor cierra el stream limpiamente. El cliente debe reconectar con backoff enviando `Last-Event-ID` (o `desde`) con el último `seq` procesado.

#### Ejemplos de cliente

Con `curl -N` (desactiva el buffering de salida):

```bash
curl -N -sS "https://<dominio-de-lectoryape>/v1/pagos/stream?desde=0" \
  -H "Authorization: Bearer $TOKEN_LECTURA"
```

Reconectando desde el último `seq` conocido (`122`):

```bash
curl -N -sS "https://<dominio-de-lectoryape>/v1/pagos/stream" \
  -H "Authorization: Bearer $TOKEN_LECTURA" \
  -H "Last-Event-ID: 122"
```

Cliente mínimo en Go (biblioteca estándar):

```go
req, _ := http.NewRequestWithContext(ctx, http.MethodGet, baseURL+"/v1/pagos/stream", nil)
req.Header.Set("Authorization", "Bearer "+tokenLectura)
req.Header.Set("Last-Event-ID", strconv.FormatInt(cursor, 10))

resp, err := (&http.Client{}).Do(req) // sin Timeout global; usar ReadTimeout o deadline por lectura > 20 s
if err != nil { /* reintentar con backoff y/o consultar GET /v1/pagos */ }
defer resp.Body.Close()

scanner := bufio.NewScanner(resp.Body)
var eventName, dataLine string
for scanner.Scan() {
	line := scanner.Text()
	if line == "" {
		if eventName == "pago" && dataLine != "" {
			var p Pago
			if json.Unmarshal([]byte(dataLine), &p) == nil {
				// En una transacción: INSERT ... ON CONFLICT (clave) DO NOTHING y cursor = p.Seq
				cursor = p.Seq
			}
		}
		eventName, dataLine = "", ""
		continue
	}
	if strings.HasPrefix(line, ":") { continue } // : ping
	if v, ok := strings.CutPrefix(line, "event:"); ok { eventName = strings.TrimSpace(v) }
	if v, ok := strings.CutPrefix(line, "data:"); ok { dataLine = strings.TrimSpace(v) }
}
```

#### Algoritmo recomendado (SSE + polling de respaldo)

1. Al iniciar, leer `cursor` de la base local del consumidor (`lectoryape_cursor`).
2. Abrir `GET /v1/pagos/stream` enviando `Last-Event-ID: <cursor>` (y el mismo `INSERT ... ON CONFLICT (clave) DO NOTHING`
   en una transacción por cada evento `pago` recibido, actualizando `cursor = pago.seq`).
3. Si el stream se corta o devuelve `503`/error temporal, reconectar con backoff (usando `Last-Event-ID: <cursor>`) y
   ejecutar un ciclo de respaldo con `GET /v1/pagos?desde=<cursor>&limite=100` (también como respaldo periódico cada
   30–60 s si se desea doble seguridad).
4. Al compartir el mismo `seq` y el mismo índice único sobre `clave`, alternar entre stream y polling nunca duplica ni
   pierde pagos.

#### Nota para proxy inverso (nginx)

Si delante del servidor hay un proxy nginx propio, desactivar el buffering y usar un `proxy_read_timeout` mayor que el
keepalive de 20 s para que no corte streams inactivos:

```nginx
location /v1/pagos/stream {
    proxy_pass http://lectoryape-server:8080;
    proxy_http_version 1.1;
    proxy_set_header Connection "";
    proxy_buffering off;
    proxy_read_timeout 60s;
}
```

#### Nota de infraestructura (PostgreSQL / PgBouncer)

El mecanismo en tiempo real (`LISTEN`/`NOTIFY`) requiere que `DATABASE_URL` conecte directamente a PostgreSQL o a través de un pooler en **modo sesión** (*session pooling*). Si se usa un pooler en **modo transacción** (como PgBouncer en *transaction mode*), los avisos `NOTIFY` no llegan al oyente y solo queda activo el respaldo periódico de consulta cada **15 segundos**.

## 6. GET /v1/estado — vigilar al lector

Devuelve el último `seq` confirmado y el estado de cada teléfono lector según su último latido (el teléfono envía uno
cada 5 minutos).

| | |
| :--- | :--- |
| Método y ruta | `GET /v1/estado` |
| Autenticación | `Authorization: Bearer <TOKEN_LECTURA>` |
| `operationId` | `obtenerEstado` |

### Respuesta 200

```json
{
  "ultimo_seq": 123,
  "umbral_en_linea_segundos": 900,
  "dispositivos": [
    {
      "device_id": "550e8400-e29b-41d4-a716-446655440000",
      "en_linea": true,
      "ultimo_latido_en": "2026-11-26T10:05:00-05:00",
      "version_app": "0.1.0",
      "pendientes": 0,
      "permiso_notificaciones": true
    }
  ]
}
```

| Campo | Tipo | Significado |
| :--- | :--- | :--- |
| `ultimo_seq` | entero `≥ 0` | Mayor `seq` confirmado en el servidor (`0` si aún no hay pagos). |
| `umbral_en_linea_segundos` | entero | Segundos sin latido tras los cuales un teléfono se considera fuera de línea (por defecto 900 = 15 min, tres latidos perdidos). |
| `dispositivos[]` | arreglo | Un elemento por teléfono que alguna vez envió latido. Vacío si ninguno lo hizo. |
| `dispositivos[].device_id` | UUID | Identificador del teléfono (el mismo de cada pago). |
| `dispositivos[].en_linea` | booleano | `true` si el último latido es más reciente que el umbral. |
| `dispositivos[].ultimo_latido_en` | fecha | Hora del último latido. |
| `dispositivos[].version_app` | texto | Versión de LectorYape instalada en el teléfono. |
| `dispositivos[].pendientes` | entero `≥ 0` | Pagos que el teléfono ya capturó pero aún no logró enviar (por ejemplo, sin red). |
| `dispositivos[].permiso_notificaciones` | booleano | `false` si el teléfono perdió el acceso a notificaciones: **ya no captura pagos**. |

### Cómo interpretarlo

| Condición | Significado | Acción sugerida |
| :--- | :--- | :--- |
| `en_linea = false` | El teléfono no reporta hace más del umbral (apagado, sin red o app detenida). | Alertar a la tienda. Los pagos de ese lapso llegarán cuando vuelva (quedan en `pendientes`). |
| `permiso_notificaciones = false` | La app no puede leer notificaciones. | Alerta urgente: hay que reactivar el permiso en el teléfono. |
| `pendientes > 0` sostenido varios minutos | El teléfono tiene pagos sin subir. | Revisar la red del teléfono. |
| `ultimo_seq > cursor` sostenido | El consumidor va atrasado. | Revisar el proceso de lectura del consumidor. |
| `dispositivos` vacío | Ningún teléfono se ha conectado aún. | Revisar la configuración de la app. |

### Ejemplo

```bash
curl -sS "https://<dominio-de-lectoryape>/v1/estado" \
  -H "Authorization: Bearer $TOKEN_LECTURA"
```

## 7. GET /health — salud del servidor

Público, **sin token**. Útil para monitoreo externo; no da información de negocio.

| Respuesta | Cuerpo | Significado |
| :--- | :--- | :--- |
| `200` | `{"status":"ok"}` | El proceso y la conexión a PostgreSQL responden. |
| `503` | Error RFC 7807 | El servidor está vivo pero no llega a PostgreSQL. |

```bash
curl -sS "https://<dominio-de-lectoryape>/health"
```

## 8. Modelo de un pago

Cada elemento de `pagos[]` en `GET /v1/pagos`:

| Campo | Tipo | Nulo | Significado |
| :--- | :--- | :--- | :--- |
| `seq` | entero `≥ 1` | no | Número de secuencia global, único, contiguo y sin saltos. Es el cursor. |
| `clave` | texto, 128 hex minúsculas | no | Clave de idempotencia: `SHA-512(device_id + "\|" + notif_key + "\|" + post_time)`. Única por pago: usarla como clave única en la base del consumidor. |
| `device_id` | UUID | no | Teléfono que capturó el pago. |
| `notif_key` | texto | no | Clave interna de la notificación en Android. Solo para trazabilidad. |
| `post_time` | entero (ms Unix) | no | Momento en que Android publicó la notificación. |
| `remitente` | texto | sí | Nombre de quien pagó, tal como lo muestra Yape (ver esquemas). |
| `monto` | texto decimal `"NN.NN"` | sí | Monto en soles, mayor que 0 cuando viene. |
| `codigo` | texto de 3 dígitos | sí | Código de seguridad del yape, cuando la notificación lo trae. |
| `esquema` | enum | no | Formato de notificación reconocido (tabla siguiente). |
| `pagado_en` | fecha | no | Hora del pago: la de la notificación en el teléfono (`post_time`). |
| `recibido_en` | fecha | no | Hora en que el servidor guardó el pago. Puede ser posterior a `pagado_en` si el teléfono estuvo sin red. |
| `texto_crudo` | texto | no | Texto completo de la notificación, sin modificar. Fuente de verdad para revisión manual. |

### Valores de `esquema`

| Valor | Origen | Ejemplo de `texto_crudo` (nombre inventado) | `remitente` | `monto` | `codigo` |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `YAPE_PAGO_CON_CODIGO_V1` | Yape a Yape | `Marta Rio* te envió un pago por S/ 0.1. El cód. de seguridad es: 264` | Nombre e inicio del apellido recortado con `*` (`Marta Rio*`) | Sí (`"0.10"`) | Normalmente sí; puede faltar |
| `YAPE_PAGO_OTRA_BILLETERA_V1` | Desde otra billetera (Plin u otra) | `Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5` | Nombre completo, sin `*` | Sí (`"19.50"`) | No (`null`) |
| `PAQUETE_SIN_ESQUEMA` | Notificación de pago de Yape con un formato aún no catalogado | Cualquiera | `null` | `null` | `null` |

Notas:

- El monto se normaliza siempre a 2 decimales: `S/ 1` llega como `"1.00"` y `S/ 10.5` como `"10.50"`.
- `PAQUETE_SIN_ESQUEMA` **es un pago real**: se guarda para no perder ninguno. El consumidor debe mostrarlo para
  revisión manual leyendo `texto_crudo`, nunca descartarlo.
- Pueden aparecer valores nuevos de `esquema` en versiones futuras (por ejemplo `..._V2`), siempre anunciados en el
  historial de la [sección 14](#14-versionado-e-historial). Un consumidor robusto trata un valor desconocido como
  `PAQUETE_SIN_ESQUEMA` (revisión manual) en lugar de fallar.

## 9. Algoritmo de consumo recomendado

El consumidor guarda **un solo número**: el último `seq` procesado. Gracias a que `seq` no tiene saltos y que el
servidor solo muestra un `seq` cuando todos los anteriores ya están confirmados, avanzar el cursor nunca salta un pago.

### Tablas del lado del consumidor (ejemplo en PostgreSQL)

```sql
CREATE TABLE yapes (
  seq          BIGINT        PRIMARY KEY,
  clave        CHAR(128)     NOT NULL UNIQUE,
  device_id    UUID          NOT NULL,
  remitente    TEXT,
  monto        NUMERIC(12,2),
  codigo       CHAR(3),
  esquema      TEXT          NOT NULL,
  pagado_en    TIMESTAMPTZ   NOT NULL,
  recibido_en  TIMESTAMPTZ   NOT NULL,
  texto_crudo  TEXT          NOT NULL,
  venta_id     BIGINT        NULL      -- se llena al conciliar
);

CREATE TABLE lectoryape_cursor (
  id     SMALLINT PRIMARY KEY CHECK (id = 1),
  ultimo BIGINT   NOT NULL
);
INSERT INTO lectoryape_cursor (id, ultimo) VALUES (1, 0);
```

### Ciclo

1. Leer `cursor` de `lectoryape_cursor`.
2. `GET /v1/pagos?desde=<cursor>&limite=100`.
3. En **una sola transacción** de la base del consumidor:
   - `INSERT INTO yapes (...) VALUES (...) ON CONFLICT (clave) DO NOTHING` por cada pago de la página.
   - `UPDATE lectoryape_cursor SET ultimo = <siguiente> WHERE id = 1`.
   - `COMMIT`.
4. Si `hay_mas` es `true`, volver al paso 2 de inmediato; si no, esperar 5–10 segundos.
5. Si algo falla antes del `COMMIT`, el cursor no avanzó: la siguiente vuelta pide la misma página y el índice único
   descarta lo que ya estaba. Nunca hay duplicados ni pagos perdidos.

Un solo proceso debe ejecutar este ciclo a la vez. Si el consumidor tiene varias réplicas, protegerlo con un bloqueo
(por ejemplo `SELECT ... FROM lectoryape_cursor WHERE id = 1 FOR UPDATE` dentro de la misma transacción, o un advisory
lock).

### Ejemplo en Python (solo biblioteca estándar)

```python
import json, os, time, urllib.request, urllib.error

BASE = os.environ["LECTORYAPE_URL"]          # https://<dominio-de-lectoryape>
TOKEN = os.environ["LECTORYAPE_TOKEN_LECTURA"]

def get(ruta):
    req = urllib.request.Request(BASE + ruta, headers={"Authorization": f"Bearer {TOKEN}"})
    with urllib.request.urlopen(req, timeout=15) as r:
        return json.load(r)

def ciclo(db):
    while True:
        cursor = db.leer_cursor()
        try:
            pagina = get(f"/v1/pagos?desde={cursor}&limite=100")
        except urllib.error.HTTPError as e:
            if e.code in (400, 401, 403):
                raise                      # error de configuración: alertar, no reintentar en bucle
            time.sleep(10); continue       # 5xx: reintentar
        except (urllib.error.URLError, TimeoutError):
            time.sleep(10); continue       # red caída: reintentar
        with db.transaccion() as tx:       # todo o nada
            for p in pagina["pagos"]:
                tx.insertar_yape(p)        # INSERT ... ON CONFLICT (clave) DO NOTHING
            tx.guardar_cursor(pagina["siguiente"])
        if not pagina["hay_mas"]:
            time.sleep(5)
```

### Ejemplo en TypeScript (Node 18+, `fetch` nativo)

```ts
const BASE = process.env.LECTORYAPE_URL!;
const TOKEN = process.env.LECTORYAPE_TOKEN_LECTURA!;

type Pago = {
  seq: number; clave: string; device_id: string; notif_key: string; post_time: number;
  remitente: string | null; monto: string | null; codigo: string | null;
  esquema: "YAPE_PAGO_CON_CODIGO_V1" | "YAPE_PAGO_OTRA_BILLETERA_V1" | "PAQUETE_SIN_ESQUEMA" | string;
  pagado_en: string; recibido_en: string; texto_crudo: string;
};
type PaginaPagos = { pagos: Pago[]; siguiente: number; hay_mas: boolean };

export async function leerPagina(desde: number): Promise<PaginaPagos> {
  const res = await fetch(`${BASE}/v1/pagos?desde=${desde}&limite=100`, {
    headers: { Authorization: `Bearer ${TOKEN}` },
    signal: AbortSignal.timeout(15_000),
  });
  if (!res.ok) {
    const problema = await res.json().catch(() => null); // application/problem+json
    throw Object.assign(new Error(problema?.detail ?? res.statusText), { status: res.status });
  }
  return res.json();
}
// Ciclo: igual que en Python. Guardar `monto` como decimal exacto (string → NUMERIC), nunca Number.
```

### Conciliar con ventas

La API entrega pagos; decidir a qué venta corresponde cada uno es tarea del consumidor. Criterios habituales:

- `monto` igual al total de la venta y `pagado_en` dentro de la ventana de cobro.
- Si la caja pide el código de seguridad al cliente, comparar `codigo` (solo en `YAPE_PAGO_CON_CODIGO_V1`).
- Un `seq` concilia una sola venta: marcarlo (`venta_id`) para no usarlo dos veces.
- Dos pagos del mismo monto y el mismo remitente son **dos pagos distintos** si tienen `clave` distinta.

## 10. Errores y reintentos

Todos los errores tienen el mismo formato RFC 7807 (`Content-Type: application/problem+json`):

```json
{
  "type": "about:blank",
  "title": "No autorizado",
  "status": 401,
  "detail": "Falta el token Bearer o es inválido."
}
```

| Código | `title` | Causa | ¿Reintentar? |
| :--- | :--- | :--- | :--- |
| `400` | `Solicitud inválida` | `desde` o `limite` fuera de rango o no numéricos. `detail` explica cuál. | No: corregir la petición. |
| `401` | `No autorizado` | Falta `Authorization`, no empieza por `Bearer` o el token no es válido. | No en bucle: revisar el secreto (¿se rotó?). Alertar. |
| `403` | `Prohibido` | Token válido pero del tipo equivocado (token de app en un endpoint de lectura). | No: usar el token de lectura. |
| `404` | `No encontrado` | Ruta inexistente (por ejemplo `/v1/pago` o `/pagos` sin `/v1`). | No: corregir la ruta. |
| `405` | `Método no permitido` | Método no soportado en esa ruta (por ejemplo `DELETE /v1/pagos`). | No. |
| `500` | `Error interno del servidor` | Fallo inesperado del servidor. | Sí, con espera creciente. |
| `502`/`503`/`504` | — | Servidor reiniciándose, sin base de datos o proxy sin respuesta. | Sí, con espera creciente. |
| Red / timeout | — | Sin conexión o más de 15 s sin respuesta. | Sí, con espera creciente. |

Espera creciente sugerida: 2, 4, 8, 16, 30 s y luego cada 30 s. Como el cursor solo avanza tras un `COMMIT` exitoso,
reintentar nunca duplica ni pierde pagos. Los cuerpos de `502`/`504` los genera el proxy y pueden no ser JSON.

## 11. Casos borde y preguntas frecuentes

**¿Por dónde empiezo la primera vez?** Con `desde=0`. Se recorren todas las páginas (`hay_mas = true`) hasta ponerse al
día; el servidor nunca borra pagos, así que el histórico completo está disponible.

**¿Puedo reprocesar todo?** Sí: poner el cursor en `0`. El índice único sobre `clave` evita duplicados.

**¿Un `seq` puede cambiar o desaparecer?** No. Un pago confirmado conserva su `seq` y sus datos para siempre. Si el
teléfono reenvía un pago ya registrado, el servidor responde con el mismo `seq` y no crea otro.

**¿Puede llegar un pago con `pagado_en` antiguo?** Sí. Si el teléfono estuvo sin red, envía los pagos pendientes al
volver: reciben un `seq` nuevo (mayor que los ya leídos) aunque su `pagado_en` sea de antes. Por eso el cursor se basa
en `seq` y nunca en fechas.

**¿El orden de `seq` es el orden real de los pagos?** Es el orden de llegada al servidor. Para el orden cronológico,
ordenar por `pagado_en`.

**¿Cada cuánto consultar?** `GET /v1/pagos` cada 5–10 s es suficiente (una petición trae hasta 100 pagos completos).
`GET /v1/estado` cada 1–5 min basta, ya que el latido llega cada 5 min.

**¿Hay webhooks o notificaciones push?** Sí, en tiempo real mediante **Server-Sent Events (SSE)** en
[`GET /v1/pagos/stream`](#5a-get-v1pagosstream--avisos-en-tiempo-real-sse) usando el mismo `TOKEN_LECTURA` y
`Last-Event-ID`. Webhooks salientes y WebSocket siguen fuera de alcance en `v1`.

**¿Hay límite de peticiones (rate limit)?** El servidor no aplica uno hoy. Respetar las frecuencias anteriores.

**¿Varios teléfonos?** La API ya los soporta: cada pago trae su `device_id` y `/v1/estado` lista cada teléfono. El
cursor sigue siendo uno solo, global.

## 12. Endpoints reservados para la app

Existen, pero **un consumidor no debe llamarlos**: requieren el token de app y con el token de lectura responden `403`.
Se listan solo para que un agente no los confunda con endpoints de consumo.

| Método y ruta | Uso |
| :--- | :--- |
| `POST /v1/pagos` | El teléfono registra un pago (idempotente por `clave`): `201` nuevo, `200` duplicado. |
| `POST /v1/latidos` | El teléfono informa su estado cada 5 minutos: `204`. |

## 13. Referencia rápida para agentes y LLM

```yaml
api: LectorYape
version_api: v1
contrato: contracts/openapi/openapi.yaml   # manda ante cualquier diferencia
base_url: https://<dominio-de-lectoryape>  # solo HTTPS
auth:
  tipo: Bearer estatico
  header: "Authorization: Bearer <TOKEN_LECTURA>"
  token_consumidor: TOKEN_LECTURA          # lo define y entrega el dueno del sistema; min 32 caracteres
  token_prohibido_para_consumidor: TOKEN_APP
endpoints_consumidor:
  - GET /v1/pagos?desde=<int64 >=0, def 0>&limite=<1..100, def 100>
      -> 200 {pagos: Pago[], siguiente: int64, hay_mas: bool}
  - GET /v1/pagos/stream?desde=<int64 >=0, def 0>  (o cabecera Last-Event-ID, gana Last-Event-ID)
      -> 200 text/event-stream (retry: 3000, event: pago + data: Pago JSON, : ping cada 20 s) | 503 si supera MAX_STREAMS_SSE
  - GET /v1/estado
      -> 200 {ultimo_seq, umbral_en_linea_segundos, dispositivos: [{device_id, en_linea, ultimo_latido_en, version_app, pendientes, permiso_notificaciones}]}
  - GET /health (sin token) -> 200 {status: ok} | 503
endpoints_no_usar: [POST /v1/pagos, POST /v1/latidos]   # solo token de app; con token de lectura -> 403
pago:
  seq: int64 >=1, contiguo, sin saltos, inmutable   # cursor
  clave: 128 hex, unica                             # clave unica en el consumidor
  monto: string "NN.NN" | null                      # decimal exacto, nunca float
  codigo: string 3 digitos | null
  esquema: YAPE_PAGO_CON_CODIGO_V1 | YAPE_PAGO_OTRA_BILLETERA_V1 | PAQUETE_SIN_ESQUEMA   # desconocido => revision manual
  remitente: string | null
  pagado_en, recibido_en: RFC 3339 con zona
  texto_crudo: string
algoritmo:
  - cursor = ultimo seq procesado (inicio 0)
  - GET /v1/pagos?desde=cursor&limite=100
  - en una transaccion: INSERT ... ON CONFLICT (clave) DO NOTHING; cursor = siguiente; COMMIT
  - hay_mas ? repetir ya : esperar 5-10 s
errores: application/problem+json {type, title, status, detail}
reintentar: [500, 502, 503, 504, red, timeout]   # espera creciente; cursor no avanza
no_reintentar: [400, 401, 403, 404, 405]         # corregir configuracion
cabeceras_respuesta: "Cache-Control: no-store"
timeout_servidor: 15 s
```

Checklist para un agente que implementa un consumidor:

- [ ] Token de lectura leído de un secreto, nunca escrito en código ni logs.
- [ ] Solo `https://`; llamadas desde el backend.
- [ ] Cursor persistido en la misma transacción que los pagos.
- [ ] Índice único sobre `clave`.
- [ ] `monto` como decimal exacto; fechas con zona.
- [ ] `PAQUETE_SIN_ESQUEMA` y esquemas desconocidos van a revisión manual, no se descartan.
- [ ] Reintentos con espera creciente solo para 5xx y red.
- [ ] Alertas con `/v1/estado`: `en_linea = false`, `permiso_notificaciones = false`, `pendientes > 0` sostenido.

## 14. Versionado e historial

- La versión mayor de la API va en la ruta (`/v1`). Dentro de `v1` solo se hacen cambios compatibles: campos nuevos en
  respuestas, valores nuevos de `esquema` o endpoints nuevos. Un consumidor debe ignorar campos que no conoce.
- Un cambio incompatible (quitar o renombrar un campo, cambiar un tipo o el significado de `seq`) exige `/v2`, y `/v1`
  se mantiene mientras haya consumidores.
- Cada cambio de la API empieza por el contrato (`contracts/openapi/openapi.yaml`, API First); este documento se
  actualiza en la misma rama y sube su versión. Cada release indica en sus notas (`docs/releases/`) si cambió la API.

| Documento | Fecha | API / contrato | Servidor | Cambios |
| :--- | :--- | :--- | :--- | :--- |
| `1.0` | 2026-12-07 | `v1` / `0.1.0` | `≥ 0.1.0` | Primera versión de la guía para consumidores. Describe la API publicada en `v0.1.0` sin cambios de comportamiento. Se incluye en el release siguiente a `v0.1.0`. |
| `1.1` | 2026-12-07 | `v1` / `0.1.0` | `≥ 0.2.0` | Agrega sección 5A (`GET /v1/pagos/stream` por SSE), ejemplos con `curl -N` y Go, algoritmo combinado stream + polling, nota para nginx y actualiza la pregunta frecuente sobre push. |
