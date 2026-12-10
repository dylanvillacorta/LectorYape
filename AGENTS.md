# AGENTS.md

Reglas base para todo agente (humano o IA) que trabaja en este repositorio. Este archivo define **quién hace qué**
y **cuándo se detiene un agente**.

- **Parte I (secciones 1 a 4):** núcleo portable, idéntico entre repositorios.
- **Parte II (secciones 5 en adelante):** adapta y concreta para este repositorio. No repite la especificación del
  producto: remite a ella.

Jerarquía ante conflicto: **AGENTS.md > skills > docs**. Dentro de `AGENTS.md`, la Parte II puede agregar puertas o
concretar valores, pero no relajar la Parte I. Ningún otro archivo redefine la Política de autonomía (§2).

---

# Parte I — Núcleo portable

## 1. Roles

| Rol | Dónde trabaja | Hace | No hace |
| :--- | :--- | :--- | :--- |
| **Coordinador** | Workspace raíz (`develop` o rama principal) | Planifica, escribe prompts, lanza y monitorea worktrees, revisa diffs, integra a `develop` (o abre PRs según §3), prepara releases. | Escribir código, docs o configs en la raíz. |
| **Agente de worktree** | Su worktree de Orca (`feature/*`, `fix/*`, `release/*`) | Implementa, prueba, corrige y commitea en su propia rama. | Tocar `develop`, `main` u otros worktrees. |

**Regla Cero:** la raíz solo admite lectura, `merge` y `push` de `develop`, y servicios locales de desarrollo (ver
Parte II). Todo cambio de archivos —código, docs o skills—, incluida la preparación del release, ocurre en un worktree (§4).

---

## 2. Política de autonomía (SSOT)

Por defecto **todo es autónomo**. Esta política aplica salvo que la Parte II agregue puertas adicionales. Un agente se
detiene a esperar confirmación del usuario **solo** en estas puertas:

| # | Puerta (detenerse y esperar un sí explícito) | Por qué |
| :--- | :--- | :--- |
| G1 | **Puerta de producción (publicar):** cualquier escritura en `main` (merge del PR, commit, `push`), crear o subir un tag, publicar un GitHub Release, publicar paquetes o imágenes de contenedores (GitHub Packages, GHCR u otro registro) y ejecutar scripts que escriben en producción (ver Parte II). | Publicar entrega el software a sus usuarios o a producción. Hay proyectos que despliegan desde `main` y otros desde el tag, el release o el paquete: ninguno se publica solo. |
| G2 | **Puerta de cuota:** usar la cuota propia del agente coordinador cuando se agotaron los modelos delegados (§4). | La cuota del coordinador es el último recurso. |
| G3 | **Dependencias:** subir una dependencia de versión mayor o agregar una dependencia nueva en cualquier manifiesto de dependencias (ver Parte II). | Cambia la superficie de mantenimiento a largo plazo. |

**Todo lo demás procede sin preguntar**, incluido:
- Commits, merges y `push` en ramas de trabajo (`feature/*`, `fix/*`, `release/*`) y en `develop`.
- `fetch` y `pull`.
- Crear ramas de trabajo.
- Abrir, actualizar y comentar PRs (incluido el PR hacia `main`).
- Esperar checks de CI.
- **Preparar un release completo** (§3): rama `release/vX.Y.Z`, versión, build interna de artefactos, notas y PR hacia
  `main` en verde. Preparar no es publicar.
- Crear y eliminar worktrees y ramas locales ya integradas.
- Resolver conflictos en la rama de trabajo.
- Levantar, recrear o vaciar los servicios o stack local de desarrollo (ver Parte II); migraciones locales; dependencias en versión menor o parche.

### Cómo se actúa
- **No preguntar "¿continúo?" ni "¿procedo?".** Anunciar en una línea lo que se va a hacer y hacerlo.
- **Ambigüedad de negocio:** elegir la opción más conservadora y coherente con la documentación del proyecto (ver Parte II),
  continuar y registrarla en la sección *Supuestos* del reporte. El usuario la revisa después; no bloquea el trabajo.
- **Bloqueo real** (credencial faltante, servicio externo caído): reportarlo y seguir con lo que no depende de él.
- **Al llegar a una puerta:** preparar todo lo previo, presentar el mensaje de puerta (§3 o §4) y esperar un sí explícito.
  Una aprobación cubre solo la acción presentada.

### Prohibido

Nunca, ni con aprobación implícita:
- Force push (`git push --force` / `--force-with-lease`) o reescritura de historial publicado (`git commit --amend`,
  `rebase`, `reset --hard`, `filter-branch`, `filter-repo`) en cualquier rama; se corrige con commits nuevos.
- Borrar `develop` o `main`, o ejecutar `git push --delete` sobre cualquier rama remota (las ramas en `origin` las
  gestiona el usuario).
- Modificar `user.name` o `user.email` en la configuración de Git.
- Agregar atribución de IA a commits o PRs.

---

## 3. Git y GitHub

### Commits
- Conventional Commits en español: `feat`, `fix`, `docs`, `style`, `refactor`, `test`, `chore`, con scope opcional
  (p. ej. `fix(api): ...`). Merges a `develop`: `merge: <tarea>`. Release: `release: vX.Y.Z (<resumen>)`.
- Firma solo humana: no tocar `user.name`/`user.email`; sin `Co-Authored-By`, `Signed-off-by`, "Generated with" ni
  menciones a modelos o herramientas, tampoco en descripciones de PR.
- Toda escritura de Git delegada o en la raíz usa `git -C <ruta>` y verifica antes `git -C <ruta> rev-parse --show-toplevel`
  y `git -C <ruta> branch --show-current`; si no coinciden con lo esperado, aborta. Un `cd` fallido puede publicar una
  rama protegida por error.

### Flujo con `develop` (GitFlow)

```
feature/* ─┐
fix/*     ─┴─> develop ──> release/vX.Y.Z ──PR──> main (tag vX.Y.Z + release)
                    ▲                                        │
                    └──────────────── back-merge ────────────┘
```

- Todo nace de `origin/develop` y vuelve a `develop`.
- `main` solo recibe el PR `release/vX.Y.Z → main`.
- Sin hotfixes directos a `main`: una urgencia es un `fix/*` que pasa por `develop` y sale en un release.
- Si se usan worktrees de Orca, el orquestador puede anteponer un prefijo de usuario a la rama física; usar siempre el
  nombre que devuelve `result.worktree.branch` al crear el worktree.

#### Integrar una rama de trabajo (sin puerta)

Requisito: verificación del componente tocado en verde (ver Parte II) y `git status -s` limpio.

```powershell
git -C <raíz> fetch origin
# ¿La rama ya contiene develop actual?
git -C <raíz> merge-base --is-ancestor origin/develop <rama>
```

- **Sí (exit 0):** lo que se probó es exactamente lo que se integra.
  `git -C <raíz> merge --no-ff <rama> -m "merge: <tarea>"` y `git -C <raíz> push origin develop`. Sin atribución de IA en
  commits ni mensajes.
- **No:** el resultado del merge no está probado. Se devuelve a la rama de trabajo (`git merge origin/develop` allí,
  resolviendo conflictos ahí y no en la raíz), se re-verifica y se repite.

Después, si la rama vino de un worktree: tras confirmar `git -C <raíz> merge-base --is-ancestor <rama> develop`, eliminar
el worktree y la rama local (sin puerta, §4). Nunca borrar la rama remota.

#### Preparar el release (sin puerta)

**Cuándo:** al completarse todos los ítems del backlog planificado (ver Parte II) o cuando el usuario lo ordena. No se
pide confirmación para prepararlo: el objetivo es que el usuario encuentre el producto terminado, listo para probar.

1. `develop` local igual a `origin/develop` y sin trabajo pendiente de integrar para esta versión.
2. Versión: semver sobre el último tag (`git describe --tags --abbrev=0`): `fix` → parche, `feat` → menor (o `v0.1.0`
   si no hay tags).
3. Crear el worktree `release/vX.Y.Z` desde `origin/develop` (§4). En él: subir la versión en el manifiesto, pasar la
   verificación completa, construir los artefactos (ver Parte II) y redactar las notas del release en español.
4. Hacer `push` de la rama, abrir o actualizar el PR y esperar sus checks:
   ```powershell
   gh pr create --base main --head <rama-release> --title "release: vX.Y.Z (<resumen>)" --body "<notas>"
   gh pr checks <n> --watch
   ```
5. Si la verificación, un check o la build fallan, se corrige en la misma rama `release/*` y se reconstruye. No se llega
   a la Puerta de producción (G1) con nada en rojo.
6. Los artefactos quedan construidos en el worktree de release y **no se suben a ningún sitio**: ni tag, ni GitHub
   Release, ni registro de paquetes o contenedores. Eso es publicar (G1).

#### Puerta de producción (G1) — mensaje y ejecución

Con todo en verde, el agente se detiene y presenta **un solo mensaje**:

```
Release vX.Y.Z → producción          PR #<n> · checks: verde
Commits:     git log --oneline origin/main..<rama-release>   (lista)
Cambios:     git diff --stat origin/main...<rama-release>     (resumen)
Artefactos:  <rutas locales para probar el producto terminado>
Notas:       <notas del release>
Supuestos pendientes de revisión: <lista o "ninguno">
¿Apruebas el merge a main, el tag vX.Y.Z y la publicación del release?
```

El usuario puede probar los artefactos con calma antes de responder. La aprobación cubre exactamente ese PR, ese tag y
esos artefactos. Si la rama de release cambia después, se reconstruye y se vuelve a presentar.

Tras el sí:

```powershell
gh pr merge <n> --merge --subject "release: vX.Y.Z (<resumen>)"
git -C <raíz> fetch origin --tags
git -C <raíz> tag -a vX.Y.Z origin/main -m "Release vX.Y.Z: <resumen>"
git -C <raíz> push origin vX.Y.Z
gh release create vX.Y.Z <artefactos> --title "<Producto> vX.Y.Z" --notes "<notas>"
# Back-merge obligatorio (sin puerta), para que develop no quede detrás de main:
git -C <raíz> merge --no-ff origin/main -m "chore: sincronizar release vX.Y.Z hacia develop"
git -C <raíz> push origin develop
```

Paquetes o imágenes de contenedores (si el proyecto los usa, ver Parte II) se publican en este mismo paso y con la misma
aprobación, nunca antes. Después se limpia el worktree de release (§4).

### Flujo sin `develop` (repos que solo usan `main`)

Flujo directo por PR hacia `main`:

1. **Rama de trabajo (sin puerta):** `git checkout -b <tipo>/<tarea> origin/main`.
2. **Commits y push (sin puerta):** commitear según las reglas de commits de esta sección, verificar y hacer `push` de la
   rama (`git push -u origin <rama>`).
3. **PR y checks (sin puerta):**
   ```powershell
   gh pr create --base main --head <rama> --title "<título>" --body "<descripción>"
   gh pr checks <n> --watch
   ```
   Si un check falla, corregir en la misma rama y hacer `push`.
4. **Puerta de producción (G1):** el merge del PR es la única puerta. Con checks en verde, presentar **un solo mensaje**:

```
Integrar <rama> → producción         PR #<n> · checks: verde
Commits:     git log --oneline origin/main..<rama>   (lista)
Cambios:     git diff --stat origin/main...<rama>     (resumen)
Supuestos pendientes de revisión: <lista o "ninguno">
¿Apruebas el merge a main?
```

La aprobación cubre exactamente ese PR. Tras el sí: `gh pr merge <n> --merge`. Tag, release y paquetes siguen la misma
regla que en el flujo con `develop`: solo con aprobación.

---

## 4. Orca (delegación en worktrees)

Cómo el Coordinador convierte una tarea en código integrado sin escribirlo él: delega en **Antigravity** (`agy`)
dentro de worktrees de Orca.

### Ciclo de una tarea

```
planear → crear worktree (implementación) → esperar → QA en el mismo worktree → leer reporte
        → integrar a develop → limpiar
```

Un worktree por tarea independiente. Implementación y QA comparten worktree: nunca se separan en ramas distintas.

### Modelos

| Fase | `--model` | `--effort` |
| :--- | :--- | :--- |
| Scaffolding, maquetado, tipos, docs, commits | `gemini-4-hydrogen-low` | `low` |
| Lógica de negocio, transacciones, refactor | `gemini-4-hydrogen-medium` | `medium` |
| QA: tests, casos borde, corrección in situ | `gemini-4-hydrogen-high` | `high` |
| Planificación delegada (si aplica) | `gemini-4-hydrogen-high` | `high` |
| Planificación o diagnóstico complejo | `gemini-4-hydrogen-xhigh` | `xhigh` |

### Fallback por cuota y Puerta de cuota (G2)

Tras cada fase, leer la terminal. Si aparece `Individual quota reached`, relanzar **la misma fase, mismo prompt, mismo
worktree** con el siguiente modelo:

1. Gemini 4 Hydrogen según la tabla de modelos.
2. Dentro de Antigravity: `claude-sonnet-5-5-low` o `claude-opus-5-5-low` (planificación: también `-medium`).
3. Subagentes propios del Coordinador → **Puerta de cuota (G2)** (§2): detenerse y pedir aprobación explícita al
   usuario antes de usarlos. Volver a Antigravity cuando se renueve la cuota.

### El prompt

Todo prompt de implementación incluye:

1. **Objetivo** en una frase y el *porqué* de negocio.
2. **Fronteras:** archivos o carpetas que puede tocar. Nada fuera de ellas.
3. **Criterios de aceptación** verificables.
4. **Verificación** a correr (los comandos de verificación del componente tocado, ver Parte II) y **commit** en su rama
   con Conventional Commits y `git -C` (§3).
5. **Autonomía:** "No preguntes; ante una ambigüedad elige lo más conservador según la documentación del proyecto y
   anótalo en Supuestos."
6. **Reporte final** con este formato exacto:
   ```
   Estado: listo | bloqueado (motivo)
   Cambios: <archivos y qué se hizo>
   Verificación: <comando> → <resultado>
   Supuestos: <decisiones tomadas sin consultar, o ninguno>
   Pendientes: <lo que quedó fuera, o ninguno>
   ```

El prompt de QA agrega: revisar el diff contra los criterios, cubrir casos borde, corregir en el mismo worktree y
re-verificar. QA commitea sus correcciones; no integra ni hace push a `develop`.

Formato del texto (se pasa a `agy` por PowerShell 5.1): **sin comillas dobles, backticks ni emoji**; usar «» o nada.
Un prompt largo se escribe en un archivo y se envía desde Bash con `--prompt "$(cat archivo)"`.

### Comandos y monitoreo

```powershell
# Crear worktree con el agente de implementación
orca worktree create --name feature/<tarea> --base-branch origin/develop --agent antigravity `
  --model <modelo> --effort <nivel> --prompt "<prompt>" --no-parent --activate --json
# Guardar result.agentTerminalHandle, result.worktree.branch y la ruta del worktree. Selector: path:<ruta> (name:<rama> no resuelve).
# Orca puede anteponer un prefijo de usuario a la rama física: usar siempre result.worktree.branch.

# Fase siguiente (QA o fallback): nuevo agente en el mismo worktree
orca agent launch --agent antigravity --worktree path:<ruta> --model <modelo> --effort <nivel> --prompt "<prompt>" --focus --json

# Seguimiento en la misma TUI
orca terminal send --terminal <h> --text "<texto>" --enter --json   # sin --enter no se envía

# Esperar
orca terminal wait --terminal <h> --for tui-idle --timeout-ms <ms>
orca terminal read --terminal <h>
```

Reglas de monitoreo:
- Tras lanzar, `terminal read` una vez para confirmar que el agente arrancó; si `agy` reporta `unexpected argument`,
  el prompt tiene caracteres prohibidos (ver formato del prompt arriba).
- `tui-idle` puede volver antes de tiempo: si las últimas líneas contienen `esc to cancel`, sigue trabajando; volver a
  esperar.
- Un `wait` con una opción mal escrita falla al instante con exit 0: revisar `"ok": false` en la salida.
- Pantalla de un carácter por línea: `orca terminal switch --terminal <h>`.

### Cierre de una tarea

1. Leer el reporte. `bloqueado` o verificación en rojo → nueva fase de QA, no integración.
2. Revisar el diff (`git diff origin/develop...<rama>`): fronteras respetadas y criterios cumplidos.
3. **Integrar a `develop`:** seguir el procedimiento de integración de §3 (guardia `git -C <raíz>`, `fetch`,
   `merge-base`, `merge --no-ff` y `push`; si no es ancestro, devolver al worktree). Si la tarea es un ítem del backlog
   (ver Parte II), la misma rama lo marca como completado.
4. **Limpiar** (sin puerta), tras confirmar `git -C <raíz> merge-base --is-ancestor <rama> develop`:
   ```powershell
   orca terminal close --worktree path:<ruta> --all --json
   orca worktree rm --worktree path:<ruta> --delete-branch --json
   ```
   Solo se borra la rama local; la remota en `origin` se queda.
5. Los *Supuestos* de cada reporte se acumulan y se entregan al usuario en el resumen final o en la siguiente aprobación
   que se pida al usuario.
6. Si con esta tarea se completó el backlog planificado, se prepara el release (§3) sin preguntar.

### Paralelismo

- Máximo 3 worktrees activos.
- Solo en paralelo si sus fronteras de archivos no se cruzan; si comparten archivos (ver ejemplos en Parte II), van en
  secuencia.
- Base de datos u otros servicios en un worktree: siempre con puertos aislados, nunca los del entorno principal. Si una
  suite de pruebas (p. ej. E2E) usa puertos fijos, ejecutar un worktree a la vez.
- No se envían mensajes a un agente cuyo worktree ya fue eliminado.

---

# Parte II — Este repositorio

Este repositorio implementa **LectorYape**, app Android de uso interno que lee las notificaciones de pago de Yape, las
guarda en local y las publica sin duplicados a un servidor propio en Go (API HTTPS sobre Postgres externo). Se entrega
como un APK firmado adjunto al GitHub Release y una imagen Docker multi-arquitectura del servidor publicada en GHCR.

Estructura del monorepo: `android/` (Gradle, Kotlin), `server/` (módulo Go), `contracts/openapi/` (contrato de la API),
`deploy/` (compose de producción y de desarrollo), `scripts/` (procesos locales) y `docs/`.

## 5. Fuentes de verdad

- [contracts/openapi/openapi.yaml](contracts/openapi/openapi.yaml): contrato de la API (API First). Define endpoints
  de pagos, latido, estado y salud, autenticación Bearer con dos tokens, esquemas de petición y respuesta y formato
  uniforme de errores. Todo cambio de la API empieza por aquí; el código del servidor se genera desde este archivo y el
  cliente Android se ajusta a él. Aún no existe: es el ítem B02 del backlog y se escribe a partir de
  `docs/ARQUITECTURA.md` §4.
- [docs/ARQUITECTURA.md](docs/ARQUITECTURA.md): funcionamiento de la app (lectura, persistencia, limpieza de
  notificaciones, clave de idempotencia, publicador, latido, supervivencia del servicio, interfaz) y del servidor (capas,
  endpoints, modelo de datos, secuencia sin saltos, estado, consumo desde el sistema de ventas, seguridad). Sustituye al
  plan inicial `Lector de notificaciones de pagos de Yape (Android).md`.
- [docs/API.md](docs/API.md): guía para sistemas consumidores de la API (acceso con token de lectura, endpoints de
  lectura, modelo de pago, algoritmo de cursor, errores, ejemplos y diagrama). Se actualiza en la misma rama que cualquier
  cambio del contrato.
- [docs/DEPENDENCIAS.md](docs/DEPENDENCIAS.md): dependencias aprobadas de Android y del servidor, con versión y motivo.
- [docs/BACKLOG.md](docs/BACKLOG.md): backlog planificado del sprint, dependencias y paralelismo.

Jerarquía ante conflicto: `AGENTS.md` > `contracts/openapi/openapi.yaml` > `docs/`.

## 6. Concreciones de la Parte I

- **Gestor de paquetes:** dos toolchains, sin JavaScript (no se usa `npm`, `yarn` ni `pnpm`).
  - Android: Gradle wrapper fijado en `android/gradle/wrapper/gradle-wrapper.properties` (se usa siempre `./gradlew`,
    nunca un Gradle global), Kotlin 2.x y JDK 21 en local y en CI. Todas las versiones se declaran exactas en
    `android/gradle/libs.versions.toml`, sin rangos ni `+`, con la última estable de cada una al crear el proyecto.
    `minSdk 26` y `targetSdk` en la última API estable. El equipo de producción tiene Android 13 (API 33), que es la
    versión del emulador de pruebas. `applicationId` y `namespace`: `com.dylanvillacorta.lectoryape` (la build de
    debug agrega el sufijo `.debug`). El `applicationId` no se cambia nunca: otro id es otra app y perdería la base
    local y el permiso de acceso a notificaciones.
  - Servidor: Go `1.26.0`, fijado en `server/go.mod` (directiva `go` y `toolchain`), la misma versión en el Dockerfile
    (`golang:1.26.0-alpine` como builder) y en CI. `server/go.sum` se versiona.
  - No hay lockfiles excluidos del repositorio.
- **Manifiesto de dependencias (G3):** `android/settings.gradle.kts`, `android/build.gradle.kts`,
  `android/app/build.gradle.kts` (y cualquier otro `build.gradle.kts`), `android/gradle/libs.versions.toml` y
  `server/go.mod`. `server/go.sum` y el código generado no son manifiestos: cambian como consecuencia de ellos.
  Dependencias iniciales ya aprobadas, que se registran en `docs/DEPENDENCIAS.md`:
  - Android, build: Android Gradle Plugin, plugin de Kotlin, KSP y plugin de `kotlinx-serialization`.
  - Android, runtime: `androidx.recyclerview`, `androidx.room` (runtime, ktx y compilador), `androidx.work`
    (`work-runtime-ktx`), `kotlinx-coroutines-android`, OkHttp y `kotlinx-serialization-json`.
  - Android, pruebas: JUnit 4, `kotlinx-coroutines-test`, `androidx.test` (core, runner, ext-junit) y `room-testing`.
  - Servidor: `go-chi/chi/v5` v5.3.2, `entgo.io/ent` v0.14.6, `jackc/pgx/v5` v5.11.0, `pressly/goose/v3` v3.27.1,
    `oapi-codegen/runtime` v1.7.0, `getkin/kin-openapi` v0.149.0, `shopspring/decimal` v1.4.0 y `stretchr/testify`
    v1.12.1, con sus dependencias indirectas.
  - Herramientas de generación del servidor: `oapi-codegen` (CLI), Atlas (CLI) y el generador de `ent`.

  Prohibido en Android sin pasar por G3: Jetpack Compose, AppCompat/Material, generadores de cliente OpenAPI y
  cualquier librería de inyección de dependencias. Cualquier otra dependencia nueva o salto de versión mayor requiere G3,
  presentado con el motivo, la alternativa sin dependencia y su coste en RAM y tamaño del APK.
- **Organización del código:** definida en `docs/ARQUITECTURA.md`.
  - Android (paquetes de `android/app`): `keepalive` (servicio en primer plano, `requestRebind`, `BOOT_COMPLETED`),
    `listener` (`NotificationListenerService`; escribe en `data` y, si el modo diagnóstico está activo, en `diagnostico`),
    `data` (Room: entidades, DAO, migraciones; configuración), `diagnostico` (captura, almacenamiento JSONL UTF-8 con tope de 5 MB y proveedor de archivos de solo lectura para modo diagnóstico),
    `sync` (WorkManager: publicador, limpieza diaria; latido desde el servicio en primer plano; usa `data` y `net`),
    `net` (cliente HTTP escrito a mano según el contrato, con OkHttp y `kotlinx-serialization`) y `ui` (Views XML: formulario
    de servidor y token, visor de eventos y pantalla de diagnóstico). `listener` y `ui` pueden usar `diagnostico`; `ui` solo lee `data`, `diagnostico` y la configuración, nunca importa `listener` ni `net`.
    Un cambio de esquema Room exige migración y su prueba con `MigrationTestHelper`; prohibido
    `fallbackToDestructiveMigration` (borraría pagos pendientes del equipo).
  - Servidor (`server/`): `cmd/server` (arranque) → `internal/<dominio>` (`pagos`, `latidos`: handlers que implementan
    la interfaz generada y servicio) → `ent` (acceso a datos) y `internal/shared` (`config`, `database`, `middleware`,
    `migrate`, `response`). El código en `internal/generated/api` y el generado por `ent` no se editan a mano.
  - API First: el contrato cambia antes que el código; un endpoint que no está en el contrato no existe.
- **Archivos compartidos que obligan a secuenciar worktrees:** `android/settings.gradle.kts`,
  `android/build.gradle.kts`, `android/gradle/libs.versions.toml`, `android/app/build.gradle.kts`,
  `android/app/src/main/AndroidManifest.xml`, `android/app/schemas/**`, `contracts/openapi/openapi.yaml`,
  `server/go.mod`, `server/go.sum`, `server/ent/schema/**`, `server/migrations/**`, `deploy/**`, `VERSION` y
  `docs/BACKLOG.md`.
- **Pruebas con puertos fijos:** las del servidor, ninguna: las unitarias, de contrato y de API usan `httptest` en
  memoria y las de integración se conectan a Postgres por `DATABASE_URL`, con los puertos del worktree. Las pruebas
  instrumentadas de Android y `scripts/emulator-check.sh` usan el emulador con los puertos estándar de Android: un
  worktree a la vez.
- **Servicios locales:** todos los puertos de host de los contenedores Docker están en el rango **30620–30639**; ninguno
  fuera de él.
  - Entorno principal (`deploy/compose.dev.yml`): backend (30620) y Postgres `postgres:18.6-alpine` (30621).
  - Worktrees: cada uno que necesite servicios usa su propio par de puertos dentro de 30622–30639, nunca los del
    entorno principal.
  - Se pueden levantar, recrear o vaciar sin puerta los contenedores y volúmenes de `deploy/compose.dev.yml`.
  - Excepción autorizada para herramientas Android con puertos estándar: servidor `adb` (5037) y emuladores
    (5554–5585). No se cambian a otro rango.
- **Emulador Android:** Android Emulator oficial del SDK, imagen «Google APIs» x86_64 con API 33 (Android 13, igual
  que el equipo de producción). Requiere la Plataforma del hipervisor de Windows activada. Dos usos, ambos sin ventana:
  - Pruebas instrumentadas: Gradle Managed Device `api33`, declarado en `android/app/build.gradle.kts`.
  - Medición y resistencia: AVD `lectoryape-api33`, que `scripts/emulator-check.sh` crea si falta y arranca para
    instalar el APK, simular pagos, medir el PSS y probar reinicio (`adb reboot`), Doze (`dumpsys deviceidle
    force-idle`) y falta de red (`cmd connectivity airplane-mode enable`).
  - El emulador y sus datos se pueden crear, arrancar, vaciar o recrear sin puerta.
  - Simulación de pagos: solo la build de debug acepta, además de Yape, las notificaciones de `com.android.shell`, que
    se publican con `adb shell cmd notification post` usando el formato real de las notificaciones de Yape registrado
    en la Etapa 1. La build de release solo escucha a Yape.
- **Scripts que escriben en producción:** ninguno hoy. Los scripts de `scripts/` son procesos locales
  (`generate-contracts.sh`, `db-migrate-diff.sh`, `run-compose-dev.sh`, `pg-dump.sh`, `bump-compose-tag.sh`,
  `verify-docker.sh`, `emulator-check.sh`); `pg-dump.sh` solo lee. Las migraciones las aplica Goose al arrancar el
  servidor, así que llegan a producción solo al desplegar una imagen publicada. Apuntar cualquier proceso o el servidor local a la base de datos de
  producción con permisos de escritura es puerta **G1**. Publicar la imagen en GHCR y el APK en el GitHub Release es
  puerta **G1**.
- **Equipo de producción:** el teléfono que captura los pagos es producción. Instalar, actualizar o desinstalar la app
  en él, o cambiar sus permisos y ajustes, es puerta **G1**, y lo hace el usuario a mano desde el APK del Release:
  ningún agente instala nada en él. Las pruebas instrumentadas, la medición de memoria y las pruebas de resistencia se
  hacen en el emulador. Lo que el emulador no puede validar (contenido de las notificaciones reales de Yape con la
  pantalla bloqueada y su configuración de privacidad, Etapa 1) se valida a mano en el equipo real.

## 7. Verificación obligatoria

En orden, todo en verde antes de integrar a `develop`. Se corre la verificación de cada componente tocado.

Android (en `android/`):

1. `./gradlew lint` (Android Lint de AGP).
2. `./gradlew test` (pruebas unitarias).
3. `./gradlew assembleRelease` (build de release; sin firma si el keystore no está en el entorno) y `git diff
   --exit-code app/schemas` (el esquema Room exportado está commiteado).
4. `./gradlew api33DebugAndroidTest` (pruebas instrumentadas en el Gradle Managed Device: lector, Room y
   migraciones), si se tocó `keepalive`, `listener`, `data` o `sync`.

Servidor (en `server/`, y desde la raíz para los scripts):

1. `bash scripts/generate-contracts.sh && git diff --exit-code` (el código generado coincide con el contrato).
2. `gofmt -l .` sin salida (formato).
3. `go vet ./...` (análisis estático).
4. `go test ./...`: pruebas de contrato (cada operación del contrato tiene `operationId`, tags, respuestas de éxito y
   errores uniformes), pruebas de API con `httptest` sobre todos los endpoints con peticiones bien formadas y mal
   formadas (sin token, token inválido, JSON roto, campos faltantes o con tipo incorrecto, monto inválido, pago
   duplicado con la misma clave que responde OK sin insertar dos veces) comprobando código y cuerpo, y pruebas de
   integración contra el Postgres de desarrollo por `DATABASE_URL`.
5. `go build ./...` (compilación).
6. `bash scripts/verify-docker.sh` si se tocó `server/`, `contracts/` o `deploy/` (ver §8).

Para cambios exclusivos de documentación (`docs/` o `AGENTS.md`) basta con revisar el `git diff`.

## 8. Release

- **Preparado sin puerta:** rama `release/vX.Y.Z`, versión en `VERSION` (Android toma de ahí `versionName` y calcula
  `versionCode = X*10000 + Y*100 + Z`; el servidor la recibe por `-ldflags -X`), actualizar `deploy/docker-compose.yml`
  con `scripts/bump-compose-tag.sh X.Y.Z` dentro del mismo PR hacia `main` (para que al aprobar G1 `main` quede
  apuntando al tag exacto de la última release), build de producción (binario del servidor dentro de la imagen y APK en
  `android/app/build/outputs/apk/release/`), imagen Docker construida y probada en local (`bash
  scripts/verify-docker.sh`: arranque contra el Postgres de desarrollo, migraciones aplicadas, healthcheck `GET
  /health`, usuario no-root), APK firmado en local como `LectorYape-vX.Y.Z.apk` con el keystore fuera del repositorio
  (ruta y contraseñas por variables de entorno), memoria y resistencia
  comprobadas en el emulador con `bash scripts/emulator-check.sh` (TOTAL PSS de `adb shell dumpsys meminfo` con la app
  en reposo y la UI cerrada de 50 MB o menos; si lo supera, es un fallo y no se llega a G1), notas de release en
  español y PR hacia `main` en verde.
- **Puerta de producción (G1):** hacer merge a `main`, crear el tag `vX.Y.Z`, publicar el GitHub Release con
  `LectorYape-vX.Y.Z.apk` adjunto y subir el manifiesto multi-arquitectura
  (`linux/amd64`, `linux/arm64`) a GHCR
  (`ghcr.io/dylanvillacorta/lectoryape-server`); la imagen la publica `.github/workflows/docker.yml` al empujar el tag.
  Requiere el mensaje único de G1 y esperar un sí explícito del usuario. Ese único sí cubre todo lo anterior; tras él se
  continúa sin parar: back-merge a `develop`, seguir el workflow del tag (`gh run watch`), comprobar que la imagen tiene
  sus tags en GHCR y que el Release tiene el APK, y reportar el producto entregado.
- **Tags de imagen Docker en GHCR:** `X.Y.Z`, `X.Y`, `latest` y `<sha-corto>`.
- **Despliegue:** compose (`docker compose` o `docker stack deploy` en Docker Swarm, con el mismo
  `deploy/docker-compose.yml`) hace `pull` de la imagen publicada por tag exacto; cada nodo obtiene su arquitectura del
  manifiesto multi-arch. El compose de producción solo lleva el servidor: Postgres es externo y se recibe por
  `DATABASE_URL` como secreto, junto con el token de la API. La imagen es **privada** en GHCR: cada nodo hace
  `docker login ghcr.io` con un token de solo lectura (`read:packages`) antes del `pull`; ese token no entra al
  repositorio. TLS termina en nginx, que es el único servicio expuesto a Internet: el servidor escucha HTTP solo en la
  red interna, el compose de producción no publica puertos del servidor en el host y la app siempre usa la URL HTTPS
  de nginx. El usuario instala a mano en el equipo de producción el APK del Release (§6).
- **Lo que el release requiere y aún no existe:** `scripts/bump-compose-tag.sh`, `scripts/verify-docker.sh`,
  `scripts/emulator-check.sh`, el Gradle Managed Device `api33`,
  `.github/workflows/docker.yml` (verificación del servidor, build con QEMU y Buildx para `linux/amd64` y `linux/arm64`,
  sin publicar en PRs, y publicación en GHCR solo al empujar el tag `vX.Y.Z`), `.github/workflows/android.yml` (lint,
  test y build sin firmar), `server/Dockerfile`, `deploy/docker-compose.yml` y el archivo `VERSION`.
