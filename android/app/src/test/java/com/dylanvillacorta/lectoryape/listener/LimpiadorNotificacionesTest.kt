package com.dylanvillacorta.lectoryape.listener

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class LimpiadorNotificacionesTest {

    private val yapePackage = "com.bcp.innovacxion.yapeapp"

    @Test
    fun cancelaSoloYapeOShellEnDebugCuandoEstaConfirmadaYEsDescartable() {
        val decisionYape = LimpiadorNotificaciones.evaluarCancelacion(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "0|$yapePackage|1|null|1000",
            resultadoProcesamiento = ResultadoProcesamiento.CONFIRMADO
        )
        assertEquals(DecisionLimpieza.Cancelar, decisionYape)

        val decisionShellDebug = LimpiadorNotificaciones.evaluarCancelacion(
            packageName = NotificationLogFormatter.SHELL_PACKAGE_NAME,
            yapePackageName = yapePackage,
            allowShell = true,
            isOngoing = false,
            isClearable = true,
            key = "0|com.android.shell|1|yape-sim|1000",
            resultadoProcesamiento = ResultadoProcesamiento.CONFIRMADO
        )
        assertEquals(DecisionLimpieza.Cancelar, decisionShellDebug)
    }

    @Test
    fun nuncaCancelaOtrosPaquetesNiShellEnRelease() {
        val shellEnRelease = LimpiadorNotificaciones.evaluarCancelacion(
            packageName = NotificationLogFormatter.SHELL_PACKAGE_NAME,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-shell",
            resultadoProcesamiento = ResultadoProcesamiento.CONFIRMADO
        )
        assertTrue(shellEnRelease is DecisionLimpieza.Omitir)

        listOf("com.whatsapp", "com.android.systemui", "com.dylanvillacorta.lectoryape.debug", null, "", "   ").forEach { pkg ->
            val decision = LimpiadorNotificaciones.evaluarCancelacion(
                packageName = pkg,
                yapePackageName = yapePackage,
                allowShell = true,
                isOngoing = false,
                isClearable = true,
                key = "k-$pkg",
                resultadoProcesamiento = ResultadoProcesamiento.CONFIRMADO
            )
            assertTrue("No debe cancelar paquete $pkg", decision is DecisionLimpieza.Omitir)
        }

        val yapeVacio = LimpiadorNotificaciones.evaluarCancelacion(
            packageName = "",
            yapePackageName = "",
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-empty",
            resultadoProcesamiento = ResultadoProcesamiento.CONFIRMADO
        )
        assertTrue(yapeVacio is DecisionLimpieza.Omitir)
    }

    @Test
    fun omiteSiProcesamientoFallaAunqueSeaYape() {
        val decision = LimpiadorNotificaciones.evaluarCancelacion(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-yape",
            resultadoProcesamiento = ResultadoProcesamiento.FALLIDO
        )
        assertTrue(decision is DecisionLimpieza.Omitir)
        assertTrue((decision as DecisionLimpieza.Omitir).motivo.contains("fallido"))
    }

    @Test
    fun omiteNotificacionesEnCursoONoDescartablesAunqueSeanDeYape() {
        val ongoing = LimpiadorNotificaciones.evaluarCancelacion(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = true,
            isClearable = true,
            key = "k-ongoing",
            resultadoProcesamiento = ResultadoProcesamiento.CONFIRMADO
        )
        assertTrue(ongoing is DecisionLimpieza.Omitir)
        assertTrue((ongoing as DecisionLimpieza.Omitir).motivo.contains("isOngoing"))

        val nonClearable = LimpiadorNotificaciones.evaluarCancelacion(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = false,
            key = "k-noclear",
            resultadoProcesamiento = ResultadoProcesamiento.CONFIRMADO
        )
        assertTrue(nonClearable is DecisionLimpieza.Omitir)
        assertTrue((nonClearable as DecisionLimpieza.Omitir).motivo.contains("isClearable"))
    }

    @Test
    fun omiteSiKeyEsNulaOVacia() {
        val nullKey = LimpiadorNotificaciones.evaluarCancelacion(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = null,
            resultadoProcesamiento = ResultadoProcesamiento.CONFIRMADO
        )
        assertTrue(nullKey is DecisionLimpieza.Omitir)

        val blankKey = LimpiadorNotificaciones.evaluarCancelacion(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "   ",
            resultadoProcesamiento = ResultadoProcesamiento.CONFIRMADO
        )
        assertTrue(blankKey is DecisionLimpieza.Omitir)
    }

    @Test
    fun procesarYLimpiarEjecutaProcesarAntesDeCancelar() {
        val eventos = mutableListOf<String>()

        LimpiadorNotificaciones.procesarYLimpiar(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "key-123",
            procesar = {
                eventos.add("procesar")
                ResultadoProcesamiento.CONFIRMADO
            },
            alCancelar = { key -> eventos.add("cancelar:$key") },
            alOmitir = { motivo -> eventos.add("omitir:$motivo") }
        )

        assertEquals(listOf("procesar", "cancelar:key-123"), eventos)
    }

    @Test
    fun procesarYLimpiarNoCancelaSiProcesarFallaOLanzaExcepcion() {
        var cancelado = false
        var motivoOmitido: String? = null

        LimpiadorNotificaciones.procesarYLimpiar(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "key-fail",
            procesar = { ResultadoProcesamiento.FALLIDO },
            alCancelar = { cancelado = true },
            alOmitir = { motivoOmitido = it }
        )
        assertFalse(cancelado)
        assertTrue(motivoOmitido != null)

        motivoOmitido = null
        LimpiadorNotificaciones.procesarYLimpiar(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "key-throw",
            procesar = { throw IllegalStateException("fallo simulado") },
            alCancelar = { cancelado = true },
            alOmitir = { motivoOmitido = it }
        )
        assertFalse(cancelado)
        assertTrue(motivoOmitido != null)
    }

    @Test
    fun procesarYLimpiarNoProcesaNiCancelaOtroPaquete() {
        var procesado = false
        var cancelado = false
        var motivoOmitido: String? = null

        LimpiadorNotificaciones.procesarYLimpiar(
            packageName = "com.whatsapp",
            yapePackageName = yapePackage,
            allowShell = true,
            isOngoing = false,
            isClearable = true,
            key = "key-wa",
            procesar = {
                procesado = true
                ResultadoProcesamiento.CONFIRMADO
            },
            alCancelar = { cancelado = true },
            alOmitir = { motivoOmitido = it }
        )

        assertFalse(procesado)
        assertFalse(cancelado)
        assertTrue(motivoOmitido?.contains("com.whatsapp") == true)
    }

    @Test
    fun coordinadorEvitaDobleProcesamientoYCancelacionConcurrenteOSeguida() {
        val coordinador = CoordinadorLimpieza()
        val procesados = AtomicInteger(0)
        val cancelados = AtomicInteger(0)
        val omitidos = AtomicInteger(0)
        val inicio = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(4)

        try {
            val futuros = (1..8).map {
                pool.submit {
                    assertTrue(inicio.await(5, TimeUnit.SECONDS))
                    coordinador.procesarYLimpiar(
                        packageName = yapePackage,
                        yapePackageName = yapePackage,
                        allowShell = false,
                        isOngoing = false,
                        isClearable = true,
                        key = "key-dup",
                        postTime = 1795791930000L,
                        procesar = {
                            procesados.incrementAndGet()
                            Thread.sleep(20)
                            ResultadoProcesamiento.CONFIRMADO
                        },
                        alCancelar = {
                            cancelados.incrementAndGet()
                            true
                        },
                        alOmitir = { omitidos.incrementAndGet() }
                    )
                }
            }
            inicio.countDown()
            futuros.forEach { it.get(5, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        assertEquals(1, procesados.get())
        assertEquals(1, cancelados.get())
        assertEquals(7, omitidos.get())

        // Misma key con nuevo postTime (reutilizacion de key por Yape) si se procesa y cancela.
        coordinador.procesarYLimpiar(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "key-dup",
            postTime = 1795791935000L,
            procesar = {
                procesados.incrementAndGet()
                ResultadoProcesamiento.CONFIRMADO
            },
            alCancelar = {
                cancelados.incrementAndGet()
                true
            },
            alOmitir = { omitidos.incrementAndGet() }
        )

        assertEquals(2, procesados.get())
        assertEquals(2, cancelados.get())
    }

    @Test
    fun coordinadorPermiteReintentoSiProcesarOCancelarFallan() {
        val coordinador = CoordinadorLimpieza()
        val fallarProcesar = AtomicBoolean(true)
        val fallarCancelar = AtomicBoolean(true)
        var cancelados = 0

        // 1. Falla procesamiento -> no cancela y no marca como cancelada.
        coordinador.procesarYLimpiar(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "key-retry",
            postTime = 1000L,
            procesar = {
                if (fallarProcesar.get()) ResultadoProcesamiento.FALLIDO else ResultadoProcesamiento.CONFIRMADO
            },
            alCancelar = {
                cancelados++
                true
            },
            alOmitir = {}
        )
        assertEquals(0, cancelados)

        // 2. Procesamiento confirmado, pero cancelacion falla -> permite reintento.
        fallarProcesar.set(false)
        coordinador.procesarYLimpiar(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "key-retry",
            postTime = 1000L,
            procesar = { ResultadoProcesamiento.CONFIRMADO },
            alCancelar = {
                if (fallarCancelar.get()) {
                    false
                } else {
                    cancelados++
                    true
                }
            },
            alOmitir = {}
        )
        assertEquals(0, cancelados)

        // 3. Reintento exitoso -> cancela una vez y luego ya omite repeticiones.
        fallarCancelar.set(false)
        repeat(2) {
            coordinador.procesarYLimpiar(
                packageName = yapePackage,
                yapePackageName = yapePackage,
                allowShell = false,
                isOngoing = false,
                isClearable = true,
                key = "key-retry",
                postTime = 1000L,
                procesar = { ResultadoProcesamiento.CONFIRMADO },
                alCancelar = {
                    cancelados++
                    true
                },
                alOmitir = {}
            )
        }
        assertEquals(1, cancelados)
    }

    @Test
    fun omiteResumenDeGrupoYNotificacionSinContenido() {
        // Resumen de grupo real observado en Etapa 1: flags=1792 (incluye FLAG_GROUP_SUMMARY=512), sin titulo ni texto.
        val resumenConFlag = LimpiadorNotificaciones.evaluarOmisionPrevia(
            flags = 1792,
            title = null,
            text = null,
            bigText = null
        )
        assertTrue(resumenConFlag?.contains("resumen de grupo") == true)

        // Resumen de grupo con isGroupSummary=true incluso si tuviera texto.
        val resumenConTexto = LimpiadorNotificaciones.evaluarOmisionPrevia(
            flags = LimpiadorNotificaciones.FLAG_GROUP_SUMMARY,
            isGroupSummary = true,
            title = "Confirmación de Pago",
            text = "2 mensajes",
            bigText = null
        )
        assertTrue(resumenConTexto?.contains("resumen de grupo") == true)

        // Notificacion de Yape sin titulo, texto ni bigText (vacia o espacios en blanco).
        val sinContenido = LimpiadorNotificaciones.evaluarOmisionPrevia(
            flags = 16,
            title = null,
            text = "   ",
            bigText = ""
        )
        assertTrue(sinContenido?.contains("sin titulo") == true)

        // Notificacion real valida (flags=16 AUTO_CANCEL, titulo y texto presentes).
        val valida = LimpiadorNotificaciones.evaluarOmisionPrevia(
            flags = 16,
            title = "Confirmación de Pago",
            text = "Marta Rio* te envió un pago por S/ 0.1. El cód. de seguridad es: 264",
            bigText = "Marta Rio* te envió un pago por S/ 0.1. El cód. de seguridad es: 264"
        )
        assertEquals(null, valida)
    }

    @Test
    fun prohibidoCancelAllNotificationsEnCodigoFuente() {
        val mainDir = listOf(
            File("src/main"),
            File("app/src/main")
        ).firstOrNull { it.isDirectory }
            ?: error("No se encontro src/main desde ${File(".").absolutePath}")

        val sourceFiles = mainDir.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .toList()
        assertTrue("Debe existir al menos un archivo fuente en listener", sourceFiles.any { it.path.contains("listener") })

        sourceFiles.forEach { file ->
            assertFalse(
                "Uso prohibido de cancelAllNotifications en ${file.path}",
                file.readText().contains("cancelAllNotifications")
            )
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun programacionRetrasadaNoCancelaAntesDe10SegundosYCancelaALos10Segundos() = runTest {
        assertEquals(10_000L, LimpiadorNotificaciones.RETRASO_CANCELACION_MS)
        val coordinador = CoordinadorLimpieza()
        val canceladas = mutableListOf<String>()
        var procesada = false

        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-retraso-1",
            postTime = 1_000L,
            scope = this,
            retrasoMs = LimpiadorNotificaciones.RETRASO_CANCELACION_MS,
            procesar = {
                procesada = true
                ResultadoProcesamiento.CONFIRMADO
            },
            alCancelar = { key ->
                canceladas.add(key)
                true
            },
            alOmitir = {}
        )

        assertTrue(procesada)
        runCurrent()
        assertTrue(canceladas.isEmpty())

        advanceTimeBy(LimpiadorNotificaciones.RETRASO_CANCELACION_MS - 1L)
        runCurrent()
        assertTrue("No debe cancelar antes de los 10 s", canceladas.isEmpty())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf("k-retraso-1"), canceladas)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun programacionRetrasadaNuncaCancelaSiGuardadoFalla() = runTest {
        val coordinador = CoordinadorLimpieza()
        val canceladas = mutableListOf<String>()
        val omitidas = mutableListOf<String>()

        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-fallo",
            postTime = 2_000L,
            scope = this,
            retrasoMs = LimpiadorNotificaciones.RETRASO_CANCELACION_MS,
            procesar = { ResultadoProcesamiento.FALLIDO },
            alCancelar = { key ->
                canceladas.add(key)
                true
            },
            alOmitir = { omitidas.add(it) }
        )

        advanceTimeBy(LimpiadorNotificaciones.RETRASO_CANCELACION_MS * 2)
        runCurrent()
        assertTrue(canceladas.isEmpty())
        assertEquals(1, omitidas.size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun variasNotificacionesSeguidasTienenTemporizadoresIndependientes() = runTest {
        val coordinador = CoordinadorLimpieza()
        val canceladas = mutableListOf<String>()

        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-1",
            postTime = 1_000L,
            scope = this,
            retrasoMs = LimpiadorNotificaciones.RETRASO_CANCELACION_MS,
            procesar = { ResultadoProcesamiento.CONFIRMADO },
            alCancelar = { key -> canceladas.add(key); true },
            alOmitir = {}
        )

        advanceTimeBy(4_000L)
        runCurrent()

        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-2",
            postTime = 5_000L,
            scope = this,
            retrasoMs = LimpiadorNotificaciones.RETRASO_CANCELACION_MS,
            procesar = { ResultadoProcesamiento.CONFIRMADO },
            alCancelar = { key -> canceladas.add(key); true },
            alOmitir = {}
        )

        // A los 10 s desde el inicio: solo k-1 se cancela; k-2 aun espera 4 s mas.
        advanceTimeBy(6_000L)
        runCurrent()
        assertEquals(listOf("k-1"), canceladas)

        advanceTimeBy(4_000L)
        runCurrent()
        assertEquals(listOf("k-1", "k-2"), canceladas)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cancelarScopeAntesDe10SegundosDescartaCancelacionYPermiteReprocesar() = runTest {
        val coordinador = CoordinadorLimpieza()
        val canceladas = mutableListOf<String>()
        val scopeTemporal = CoroutineScope(coroutineContext + SupervisorJob())

        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-destroy",
            postTime = 1_000L,
            scope = scopeTemporal,
            retrasoMs = LimpiadorNotificaciones.RETRASO_CANCELACION_MS,
            procesar = { ResultadoProcesamiento.CONFIRMADO },
            alCancelar = { key -> canceladas.add(key); true },
            alOmitir = {}
        )

        advanceTimeBy(3_000L)
        runCurrent()
        scopeTemporal.cancel()
        advanceTimeBy(LimpiadorNotificaciones.RETRASO_CANCELACION_MS)
        runCurrent()
        assertTrue(canceladas.isEmpty())

        // Al reconectar (nuevo scope), la red de seguridad reprocesa y programa su propio retraso.
        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-destroy",
            postTime = 1_000L,
            scope = this,
            retrasoMs = LimpiadorNotificaciones.RETRASO_CANCELACION_MS,
            procesar = { ResultadoProcesamiento.CONFIRMADO },
            alCancelar = { key -> canceladas.add(key); true },
            alOmitir = {}
        )

        advanceTimeBy(LimpiadorNotificaciones.RETRASO_CANCELACION_MS)
        runCurrent()
        assertEquals(listOf("k-destroy"), canceladas)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun reenvioMismaIdentidadDuranteEsperaNoDuplicaNiCancelaDosVeces() = runTest {
        val coordinador = CoordinadorLimpieza()
        val procesados = AtomicInteger(0)
        val canceladas = mutableListOf<String>()
        val omitidas = mutableListOf<String>()

        repeat(2) {
            coordinador.procesarYProgramarLimpieza(
                packageName = yapePackage,
                yapePackageName = yapePackage,
                allowShell = false,
                isOngoing = false,
                isClearable = true,
                key = "k-dup-espera",
                postTime = 1_000L,
                scope = this,
                retrasoMs = LimpiadorNotificaciones.RETRASO_CANCELACION_MS,
                procesar = {
                    procesados.incrementAndGet()
                    ResultadoProcesamiento.CONFIRMADO
                },
                alCancelar = { key -> canceladas.add(key); true },
                alOmitir = { omitidas.add(it) }
            )
            advanceTimeBy(3_000L)
            runCurrent()
        }

        assertEquals(1, procesados.get())
        assertEquals(1, omitidas.size)
        assertTrue(canceladas.isEmpty())

        advanceTimeBy(4_000L)
        runCurrent()
        assertEquals(listOf("k-dup-espera"), canceladas)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun actualizacionConNuevaPostTimeReemplazaTemporizadorAnteriorSinCortarEspera() = runTest {
        val coordinador = CoordinadorLimpieza()
        val canceladas = mutableListOf<String>()

        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-reuso",
            postTime = 1_000L,
            scope = this,
            retrasoMs = LimpiadorNotificaciones.RETRASO_CANCELACION_MS,
            procesar = { ResultadoProcesamiento.CONFIRMADO },
            alCancelar = { key -> canceladas.add(key); true },
            alOmitir = {}
        )

        advanceTimeBy(6_000L)
        runCurrent()

        // Llega actualizacion/reutilizacion de la misma key con nuevo postTime.
        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-reuso",
            postTime = 7_000L,
            scope = this,
            retrasoMs = LimpiadorNotificaciones.RETRASO_CANCELACION_MS,
            procesar = { ResultadoProcesamiento.CONFIRMADO },
            alCancelar = { key -> canceladas.add(key); true },
            alOmitir = {}
        )

        // A los 10 s del primer aviso (4 s del segundo), NO debe haberse cancelado el nuevo aviso.
        advanceTimeBy(4_000L)
        runCurrent()
        assertTrue("El temporizador antiguo no debe cancelar la notificacion nueva antes de sus 10 s", canceladas.isEmpty())

        // A los 10 s del segundo aviso si debe cancelarse una sola vez.
        advanceTimeBy(6_000L)
        runCurrent()
        assertEquals(listOf("k-reuso"), canceladas)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun retiroManualAntesDe10SegundosCancelaEsperaSinError() = runTest {
        val coordinador = CoordinadorLimpieza()
        val canceladas = mutableListOf<String>()

        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-manual",
            postTime = 5_000L,
            scope = this,
            retrasoMs = LimpiadorNotificaciones.RETRASO_CANCELACION_MS,
            procesar = { ResultadoProcesamiento.CONFIRMADO },
            alCancelar = { key -> canceladas.add(key); true },
            alOmitir = {}
        )

        advanceTimeBy(3_000L)
        runCurrent()
        coordinador.cancelarEspera("k-manual", 5_000L)
        coordinador.cancelarEspera(null, 5_000L)

        advanceTimeBy(LimpiadorNotificaciones.RETRASO_CANCELACION_MS)
        runCurrent()
        assertTrue(canceladas.isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cambioDeRetrasoEntreDosNotificacionesAplicaALaSegundaYLaPrimeraConservaSuTiempo() = runTest {
        val coordinador = CoordinadorLimpieza()
        val canceladas = mutableListOf<String>()
        var retrasoActualMs = 10_000L

        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-1",
            postTime = 1_000L,
            scope = this,
            retrasoMs = retrasoActualMs,
            procesar = { ResultadoProcesamiento.CONFIRMADO },
            alCancelar = { key -> canceladas.add(key); true },
            alOmitir = {}
        )

        retrasoActualMs = 3_000L

        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-2",
            postTime = 2_000L,
            scope = this,
            retrasoMs = retrasoActualMs,
            procesar = { ResultadoProcesamiento.CONFIRMADO },
            alCancelar = { key -> canceladas.add(key); true },
            alOmitir = {}
        )

        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(listOf("k-2"), canceladas)

        advanceTimeBy(6_999L)
        runCurrent()
        assertEquals(listOf("k-2"), canceladas)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf("k-2", "k-1"), canceladas)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun retrasoCeroCancelaInmediatamenteSinEsperar() = runTest {
        val coordinador = CoordinadorLimpieza()
        val canceladas = mutableListOf<String>()

        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-inmediato",
            postTime = 3_000L,
            scope = this,
            retrasoMs = 0L,
            procesar = { ResultadoProcesamiento.CONFIRMADO },
            alCancelar = { key -> canceladas.add(key); true },
            alOmitir = {}
        )

        assertEquals(listOf("k-inmediato"), canceladas)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun retrasoMaximo300SegundosGuardaYEncolaDeInmediatoAntesDeCancelar() = runTest {
        val coordinador = CoordinadorLimpieza()
        val eventos = mutableListOf<String>()

        coordinador.procesarYProgramarLimpieza(
            packageName = yapePackage,
            yapePackageName = yapePackage,
            allowShell = false,
            isOngoing = false,
            isClearable = true,
            key = "k-300s",
            postTime = 4_000L,
            scope = this,
            retrasoMs = 300_000L,
            procesar = {
                eventos.add("procesado_inmediato")
                ResultadoProcesamiento.CONFIRMADO
            },
            alCancelar = { key ->
                eventos.add("cancelado:$key")
                true
            },
            alOmitir = {}
        )

        runCurrent()
        assertEquals(listOf("procesado_inmediato"), eventos)

        advanceTimeBy(299_999L)
        runCurrent()
        assertEquals(listOf("procesado_inmediato"), eventos)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf("procesado_inmediato", "cancelado:k-300s"), eventos)
    }
}
