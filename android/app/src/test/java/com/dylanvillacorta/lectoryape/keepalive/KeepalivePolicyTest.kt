package com.dylanvillacorta.lectoryape.keepalive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepalivePolicyTest {

    @Test
    fun debeIniciarServicioDesdeUiSoloCuandoNoEstaActivo() {
        assertTrue(KeepalivePolicy.debeIniciarServicioDesdeUi(servicioActivo = false))
        assertFalse(KeepalivePolicy.debeIniciarServicioDesdeUi(servicioActivo = true))
    }

    @Test
    fun debeSolicitarRebindAlArrancarSoloSiPermisoActivo() {
        assertTrue(KeepalivePolicy.debeSolicitarRebindAlArrancar(permisoNotificacionesActivo = true))
        assertFalse(KeepalivePolicy.debeSolicitarRebindAlArrancar(permisoNotificacionesActivo = false))
    }

    @Test
    fun debeSolicitarRebindRespetaPermisoYEnfriamientoSinBucles() {
        assertFalse(
            KeepalivePolicy.debeSolicitarRebind(
                permisoNotificacionesActivo = false,
                ahoraElapsedMs = 10_000L,
                ultimoRebindElapsedMs = -1L
            )
        )
        assertTrue(
            KeepalivePolicy.debeSolicitarRebind(
                permisoNotificacionesActivo = true,
                ahoraElapsedMs = 0L,
                ultimoRebindElapsedMs = -1L
            )
        )
        assertFalse(
            KeepalivePolicy.debeSolicitarRebind(
                permisoNotificacionesActivo = true,
                ahoraElapsedMs = 15_000L,
                ultimoRebindElapsedMs = 1_000L
            )
        )
        assertTrue(
            KeepalivePolicy.debeSolicitarRebind(
                permisoNotificacionesActivo = true,
                ahoraElapsedMs = 31_000L,
                ultimoRebindElapsedMs = 1_000L
            )
        )
    }

    @Test
    fun debeSolicitarPermisoPostNotificacionesDesdeApi33SiFalta() {
        assertFalse(KeepalivePolicy.debeSolicitarPermisoPostNotificaciones(sdkInt = 26, permisoConcedido = false))
        assertFalse(KeepalivePolicy.debeSolicitarPermisoPostNotificaciones(sdkInt = 32, permisoConcedido = false))
        assertTrue(KeepalivePolicy.debeSolicitarPermisoPostNotificaciones(sdkInt = 33, permisoConcedido = false))
        assertFalse(KeepalivePolicy.debeSolicitarPermisoPostNotificaciones(sdkInt = 33, permisoConcedido = true))
        assertTrue(KeepalivePolicy.debeSolicitarPermisoPostNotificaciones(sdkInt = 35, permisoConcedido = false))
    }

    @Test
    fun debeSolicitarPermisoAlAbrirSoloEnPrimerIntentoDeApi33OSuperior() {
        assertFalse(
            KeepalivePolicy.debeSolicitarPermisoPostNotificacionesAlAbrir(
                sdkInt = 32,
                permisoConcedido = false,
                estado = EstadoPostNotificaciones()
            )
        )
        assertTrue(
            KeepalivePolicy.debeSolicitarPermisoPostNotificacionesAlAbrir(
                sdkInt = 33,
                permisoConcedido = false,
                estado = EstadoPostNotificaciones()
            )
        )
        assertFalse(
            KeepalivePolicy.debeSolicitarPermisoPostNotificacionesAlAbrir(
                sdkInt = 33,
                permisoConcedido = false,
                estado = EstadoPostNotificaciones(denegaciones = 1, rechazadoPermanentemente = false)
            )
        )
        assertFalse(
            KeepalivePolicy.debeSolicitarPermisoPostNotificacionesAlAbrir(
                sdkInt = 33,
                permisoConcedido = true,
                estado = EstadoPostNotificaciones()
            )
        )
    }

    @Test
    fun trasDosRechazosPostNotificacionesAbreAjustesDeLaAppEnVezDeRepetirDialogo() {
        val inicial = EstadoPostNotificaciones()
        assertEquals(
            AccionPostNotificaciones.NO_APLICA,
            KeepalivePolicy.decidirAccionPostNotificaciones(
                sdkInt = 32,
                permisoConcedido = false,
                debeMostrarRationale = false,
                estado = inicial
            )
        )
        assertEquals(
            AccionPostNotificaciones.SOLICITAR_DIALOGO,
            KeepalivePolicy.decidirAccionPostNotificaciones(
                sdkInt = 33,
                permisoConcedido = false,
                debeMostrarRationale = false,
                estado = inicial
            )
        )

        // Cancelacion sin eleccion explicita mantiene el estado.
        val trasCancelacion = KeepalivePolicy.registrarResultadoPostNotificaciones(
            concedido = false,
            huboRespuestaExplicita = false,
            debeMostrarRationaleDespues = false,
            estadoPrevio = inicial
        )
        assertEquals(inicial, trasCancelacion)

        // Primer rechazo: Android habilita rationale; sigue permitiendo pedir el dialogo.
        val trasPrimerRechazo = KeepalivePolicy.registrarResultadoPostNotificaciones(
            concedido = false,
            huboRespuestaExplicita = true,
            debeMostrarRationaleDespues = true,
            estadoPrevio = inicial
        )
        assertEquals(EstadoPostNotificaciones(denegaciones = 1, rechazadoPermanentemente = false), trasPrimerRechazo)
        assertEquals(
            AccionPostNotificaciones.SOLICITAR_DIALOGO,
            KeepalivePolicy.decidirAccionPostNotificaciones(
                sdkInt = 33,
                permisoConcedido = false,
                debeMostrarRationale = true,
                estado = trasPrimerRechazo
            )
        )

        // Segundo rechazo: rationale vuelve a false -> rechazo permanente -> abrir ajustes de la app.
        val trasSegundoRechazo = KeepalivePolicy.registrarResultadoPostNotificaciones(
            concedido = false,
            huboRespuestaExplicita = true,
            debeMostrarRationaleDespues = false,
            estadoPrevio = trasPrimerRechazo
        )
        assertEquals(EstadoPostNotificaciones(denegaciones = 2, rechazadoPermanentemente = true), trasSegundoRechazo)
        assertEquals(
            AccionPostNotificaciones.ABRIR_AJUSTES_NOTIFICACIONES_APP,
            KeepalivePolicy.decidirAccionPostNotificaciones(
                sdkInt = 33,
                permisoConcedido = false,
                debeMostrarRationale = false,
                estado = trasSegundoRechazo
            )
        )

        // Si posteriormente se concede, se reinicia el estado.
        val trasConceder = KeepalivePolicy.registrarResultadoPostNotificaciones(
            concedido = true,
            huboRespuestaExplicita = true,
            debeMostrarRationaleDespues = false,
            estadoPrevio = trasSegundoRechazo
        )
        assertEquals(EstadoPostNotificaciones(denegaciones = 0, rechazadoPermanentemente = false), trasConceder)
    }

    @Test
    fun requiereTipoEnStartForegroundDesdeApi34() {
        assertFalse(KeepalivePolicy.requiereTipoEnStartForeground(sdkInt = 33))
        assertTrue(KeepalivePolicy.requiereTipoEnStartForeground(sdkInt = 34))
        assertTrue(KeepalivePolicy.requiereTipoEnStartForeground(sdkInt = 37))
    }

    @Test
    fun estaHabilitadoEnListaPlanaReconoceNombreCompletoYAbreviadoYSeparaDebugDeRelease() {
        val pkgDebug = "com.dylanvillacorta.lectoryape.debug"
        val pkgRelease = "com.dylanvillacorta.lectoryape"
        val cls = "com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService"
        assertTrue(KeepalivePolicy.estaHabilitadoEnListaPlana("$pkgDebug/$cls", pkgDebug, cls))
        assertTrue(
            KeepalivePolicy.estaHabilitadoEnListaPlana(
                "$pkgRelease/.listener.YapeNotificationListenerService",
                pkgRelease,
                cls
            )
        )
        assertTrue(
            KeepalivePolicy.estaHabilitadoEnListaPlana(
                "com.otro/com.otro.Svc:$pkgDebug/$cls",
                pkgDebug,
                cls
            )
        )
        assertFalse(KeepalivePolicy.estaHabilitadoEnListaPlana("$pkgRelease/$cls", pkgDebug, cls))
        assertFalse(KeepalivePolicy.estaHabilitadoEnListaPlana(null, pkgDebug, cls))
        assertFalse(KeepalivePolicy.estaHabilitadoEnListaPlana("", pkgDebug, cls))
        assertFalse(KeepalivePolicy.estaHabilitadoEnListaPlana("com.otro/$cls", pkgDebug, cls))
    }
}
