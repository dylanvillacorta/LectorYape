package com.dylanvillacorta.lectoryape.keepalive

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
        assertFalse(KeepalivePolicy.debeSolicitarPermisoPostNotificaciones(sdkInt = 32, permisoConcedido = false))
        assertTrue(KeepalivePolicy.debeSolicitarPermisoPostNotificaciones(sdkInt = 33, permisoConcedido = false))
        assertFalse(KeepalivePolicy.debeSolicitarPermisoPostNotificaciones(sdkInt = 33, permisoConcedido = true))
        assertTrue(KeepalivePolicy.debeSolicitarPermisoPostNotificaciones(sdkInt = 35, permisoConcedido = false))
    }

    @Test
    fun requiereTipoEnStartForegroundDesdeApi34() {
        assertFalse(KeepalivePolicy.requiereTipoEnStartForeground(sdkInt = 33))
        assertTrue(KeepalivePolicy.requiereTipoEnStartForeground(sdkInt = 34))
        assertTrue(KeepalivePolicy.requiereTipoEnStartForeground(sdkInt = 37))
    }

    @Test
    fun estaHabilitadoEnListaPlanaReconoceNombreCompletoYAbreviado() {
        val pkg = "com.dylanvillacorta.lectoryape.debug"
        val cls = "com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService"
        assertTrue(KeepalivePolicy.estaHabilitadoEnListaPlana("$pkg/$cls", pkg, cls))
        assertTrue(
            KeepalivePolicy.estaHabilitadoEnListaPlana(
                "com.otro/com.otro.Svc:$pkg/$cls",
                pkg,
                cls
            )
        )
        assertFalse(KeepalivePolicy.estaHabilitadoEnListaPlana(null, pkg, cls))
        assertFalse(KeepalivePolicy.estaHabilitadoEnListaPlana("", pkg, cls))
        assertFalse(KeepalivePolicy.estaHabilitadoEnListaPlana("com.otro/$cls", pkg, cls))
    }
}
