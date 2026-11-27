package com.dylanvillacorta.lectoryape.listener

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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

        listOf("com.whatsapp", "com.android.systemui", "com.dylanvillacorta.lectoryape.debug", null, "").forEach { pkg ->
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
    fun prohibidoCancelAllNotificationsEnCodigoFuente() {
        val mainJavaDir = listOf(
            File("src/main/java"),
            File("app/src/main/java")
        ).firstOrNull { it.isDirectory }
            ?: error("No se encontro src/main/java desde ${File(".").absolutePath}")

        val ktFiles = mainJavaDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Debe existir al menos un archivo en listener", ktFiles.any { it.path.contains("listener") })

        val blockCommentRegex = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
        val lineCommentRegex = Regex("//.*")

        ktFiles.forEach { file ->
            val sinComentarios = file.readText()
                .replace(blockCommentRegex, "")
                .replace(lineCommentRegex, "")
            assertFalse(
                "Uso prohibido de cancelAllNotifications en ${file.path}",
                sinComentarios.contains("cancelAllNotifications")
            )
        }
    }
}
