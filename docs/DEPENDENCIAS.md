# Dependencias aprobadas — LectorYape

Lista cerrada. Agregar una dependencia nueva o subir una versión mayor es puerta **G3** ([AGENTS.md](../AGENTS.md) §2
y §6): se presenta con el motivo, la alternativa sin dependencia y su coste en RAM y tamaño del APK. Versiones menores
y parches proceden sin puerta, y se actualizan aquí en la misma rama.

## Android (`android/`)

Gradle wrapper `9.9.3`, Kotlin `2.4.21` (soporte integrado de AGP 9.x), `compileSdk 37` (`minorApiLevel = 2`, plataforma `android-37.2`), `targetSdk 37`, `minSdk 26`, JDK `21`. Versiones exactas en
`android/gradle/libs.versions.toml`:

| Dependencia | Versión | Tipo | Motivo |
| :--- | :--- | :--- | :--- |
| Android Gradle Plugin | `9.5.3` | build | Toolchain obligatorio de Android; incluye Kotlin integrado (sin `org.jetbrains.kotlin.android`), Android Lint y Gradle Managed Devices |
| Kotlin (integrado en AGP 9.x) | `2.4.21` | build | Lenguaje oficial de Android; compilador alineado a `2.4.21` vía `kotlin-gradle-plugins-bom` |
| KSP | `2.3.14` | build | Generación de código de Room al compilar, sin reflexión |
| Plugin `kotlinx-serialization` | `2.4.21` | build | Generación de serializadores JSON al compilar |
| `androidx.recyclerview` | `1.4.0` | runtime | Lista eficiente del visor de eventos |
| `androidx.room` (runtime, ktx, compilador) | `2.8.5` | runtime | Persistencia estándar sobre SQLite, SQL validado al compilar, migraciones probadas. WorkManager ya incluye `room-runtime`: coste marginal casi nulo |
| `androidx.work` (`work-runtime-ktx`) | `2.12.0` | runtime | Trabajo diferido con red, reintentos con backoff, sobrevive a reinicios y a Doze |
| `kotlinx-coroutines-android` | `1.11.0` | runtime | Concurrencia estándar de Kotlin, pequeña |
| OkHttp | `5.5.1` | runtime | Cliente HTTP estándar de Android |
| `kotlinx-serialization-json` | `1.13.0` | runtime | JSON oficial de Kotlin, sin reflexión (menos RAM que Gson) |
| JUnit 4 | `4.13.2` | pruebas | Pruebas unitarias |
| `kotlinx-coroutines-test` | `1.11.0` | pruebas | Pruebas de código con corrutinas |
| `androidx.test` (`core` / `runner` / `ext-junit`) | `1.7.0` / `1.7.0` / `1.3.0` | pruebas | Pruebas instrumentadas en el emulador |
| `room-testing` | `2.8.5` | pruebas | `MigrationTestHelper` para probar cada migración |

Prohibido sin G3: Jetpack Compose, AppCompat, Material Components, generadores de cliente OpenAPI, librerías de
inyección de dependencias, Gson/Moshi/Retrofit.

## Servidor (`server/`)

Go `1.26.0` (directiva `go` y `toolchain` en `server/go.mod`; builder `golang:1.26.0-alpine`). Mismo stack que el
backend de referencia `dycae-sistema-venta`.

| Módulo | Versión | Motivo |
| :--- | :--- | :--- |
| `github.com/go-chi/chi/v5` | v5.3.2 | Router HTTP ligero; servidor generado por oapi-codegen (`chi-server`) |
| `entgo.io/ent` | v0.14.6 | ORM schema-first con código type-safe y transacciones; feature `sql/lock` para `FOR UPDATE` |
| `github.com/jackc/pgx/v5` | v5.11.0 | Driver de Postgres de referencia |
| `github.com/pressly/goose/v3` | v3.27.1 | Migraciones SQL versionadas, embebidas y aplicadas al arrancar |
| `github.com/oapi-codegen/runtime` | v1.7.0 | Runtime del código generado desde el contrato |
| `github.com/getkin/kin-openapi` | v0.149.0 | Validación de peticiones contra el contrato y pruebas de contrato |
| `github.com/shopspring/decimal` | v1.4.0 | Montos `NUMERIC(12,2)` sin errores de coma flotante |
| `github.com/stretchr/testify` | v1.12.1 | Aserciones en pruebas |

Más sus dependencias indirectas, fijadas en `server/go.sum`.

Herramientas de generación (no se enlazan en el binario):

| Herramienta | Uso |
| :--- | :--- |
| `oapi-codegen` (CLI) | Genera `internal/generated/api` desde `contracts/openapi/openapi.yaml` (`scripts/generate-contracts.sh`) |
| Atlas (CLI) | Genera migraciones goose desde `ent/schema` (`scripts/db-migrate-diff.sh`) |
| Generador de `ent` | Genera el código de acceso a datos desde `ent/schema` |

No se usan: JWT (los tokens son estáticos, comparados con `crypto/subtle`), Redis/Valkey ni `google/uuid` (la clave
es un hash).

## Infraestructura

| Imagen | Uso |
| :--- | :--- |
| `golang:1.26.0-alpine` | Builder del servidor |
| Imagen runtime mínima no-root (distroless estática o `alpine` con usuario sin privilegios) | Runtime del servidor; se elige en el scaffolding y se registra aquí |
| `postgres:18.6-alpine` | Postgres de desarrollo en `deploy/compose.dev.yml` (producción usa un Postgres externo) |
