package com.dylanvillacorta.lectoryape.keepalive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComprobadorPermisosTest {

    private fun estadoCompleto(sdkInt: Int = 33) = EstadoSistemaPermisos(
        sdkInt = sdkInt,
        accesoNotificaciones = true,
        permisoPostNotificaciones = true,
        exencionBateria = true,
        servicioActivo = true,
        urlServidor = "https://pagos.ejemplo.com",
        tokenApp = "token-secreto"
    )

    @Test
    fun devuelveListaVaciaCuandoTodoEstaActivo() {
        val faltantes = ComprobadorPermisos.evaluarFaltantes(estadoCompleto())
        assertTrue(faltantes.isEmpty())
    }

    @Test
    fun detectaFaltaAccesoNotificaciones() {
        val faltantes = ComprobadorPermisos.evaluarFaltantes(
            estadoCompleto().copy(accesoNotificaciones = false)
        )
        assertEquals(listOf(RequisitoFaltante.ACCESO_NOTIFICACIONES), faltantes)
    }

    @Test
    fun detectaPostNotificationsSoloDesdeApi33() {
        for (sdk in 26..32) {
            val sinPermiso = ComprobadorPermisos.evaluarFaltantes(
                estadoCompleto(sdkInt = sdk).copy(permisoPostNotificaciones = false)
            )
            assertTrue("API $sdk no debe exigir POST_NOTIFICATIONS", sinPermiso.isEmpty())
        }

        val api33 = ComprobadorPermisos.evaluarFaltantes(
            estadoCompleto(sdkInt = 33).copy(permisoPostNotificaciones = false)
        )
        assertEquals(listOf(RequisitoFaltante.PERMISO_POST_NOTIFICATIONS), api33)

        val api35 = ComprobadorPermisos.evaluarFaltantes(
            estadoCompleto(sdkInt = 35).copy(permisoPostNotificaciones = false)
        )
        assertEquals(listOf(RequisitoFaltante.PERMISO_POST_NOTIFICATIONS), api35)
    }

    @Test
    fun detectaFaltaExencionBateria() {
        val faltantes = ComprobadorPermisos.evaluarFaltantes(
            estadoCompleto().copy(exencionBateria = false)
        )
        assertEquals(listOf(RequisitoFaltante.EXENCION_BATERIA), faltantes)
    }

    @Test
    fun detectaFaltaServicioActivo() {
        val faltantes = ComprobadorPermisos.evaluarFaltantes(
            estadoCompleto().copy(servicioActivo = false)
        )
        assertEquals(listOf(RequisitoFaltante.SERVICIO_ACTIVO), faltantes)
    }

    @Test
    fun detectaFaltaConfiguracionServidorSiFaltaUrlOToken() {
        val sinUrl = ComprobadorPermisos.evaluarFaltantes(
            estadoCompleto().copy(urlServidor = null)
        )
        assertEquals(listOf(RequisitoFaltante.CONFIGURACION_SERVIDOR), sinUrl)

        val urlEnBlanco = ComprobadorPermisos.evaluarFaltantes(
            estadoCompleto().copy(urlServidor = "   ")
        )
        assertEquals(listOf(RequisitoFaltante.CONFIGURACION_SERVIDOR), urlEnBlanco)

        val sinToken = ComprobadorPermisos.evaluarFaltantes(
            estadoCompleto().copy(tokenApp = "")
        )
        assertEquals(listOf(RequisitoFaltante.CONFIGURACION_SERVIDOR), sinToken)
    }

    @Test
    fun detectaCombinacionesDeFaltantesEnOrdenEstable() {
        val faltantes = ComprobadorPermisos.evaluarFaltantes(
            EstadoSistemaPermisos(
                sdkInt = 33,
                accesoNotificaciones = false,
                permisoPostNotificaciones = false,
                exencionBateria = false,
                servicioActivo = false,
                urlServidor = null,
                tokenApp = null
            )
        )
        assertEquals(
            listOf(
                RequisitoFaltante.ACCESO_NOTIFICACIONES,
                RequisitoFaltante.PERMISO_POST_NOTIFICATIONS,
                RequisitoFaltante.EXENCION_BATERIA,
                RequisitoFaltante.SERVICIO_ACTIVO,
                RequisitoFaltante.CONFIGURACION_SERVIDOR
            ),
            faltantes
        )

        val parcial = ComprobadorPermisos.evaluarFaltantes(
            estadoCompleto().copy(
                accesoNotificaciones = false,
                exencionBateria = false,
                tokenApp = null
            )
        )
        assertEquals(
            listOf(
                RequisitoFaltante.ACCESO_NOTIFICACIONES,
                RequisitoFaltante.EXENCION_BATERIA,
                RequisitoFaltante.CONFIGURACION_SERVIDOR
            ),
            parcial
        )
    }

    @Test
    fun textoNotificacionFijaMuestraNormalCuandoNoFaltaNadaYFaltaActivarCuandoHayFaltantes() {
        val normal = "Escuchando notificaciones de pago de Yape"
        val nombres = mapOf(
            RequisitoFaltante.ACCESO_NOTIFICACIONES to "acceso a notificaciones",
            RequisitoFaltante.PERMISO_POST_NOTIFICATIONS to "permiso de notificaciones",
            RequisitoFaltante.EXENCION_BATERIA to "exención de batería",
            RequisitoFaltante.SERVICIO_ACTIVO to "servicio activo",
            RequisitoFaltante.CONFIGURACION_SERVIDOR to "configuración de servidor"
        )

        val textoOk = ComprobadorPermisos.construirTextoNotificacion(
            faltantes = emptyList(),
            textoNormal = normal,
            formatearFaltantes = { "Falta activar: $it" },
            nombreRequisito = { nombres.getValue(it) }
        )
        assertEquals(normal, textoOk)

        val textoUno = ComprobadorPermisos.construirTextoNotificacion(
            faltantes = listOf(RequisitoFaltante.EXENCION_BATERIA),
            textoNormal = normal,
            formatearFaltantes = { "Falta activar: $it" },
            nombreRequisito = { nombres.getValue(it) }
        )
        assertEquals("Falta activar: exención de batería", textoUno)

        val textoVarios = ComprobadorPermisos.construirTextoNotificacion(
            faltantes = listOf(
                RequisitoFaltante.ACCESO_NOTIFICACIONES,
                RequisitoFaltante.CONFIGURACION_SERVIDOR
            ),
            textoNormal = normal,
            formatearFaltantes = { "Falta activar: $it" },
            nombreRequisito = { nombres.getValue(it) }
        )
        assertEquals(
            "Falta activar: acceso a notificaciones, configuración de servidor",
            textoVarios
        )
    }
}
