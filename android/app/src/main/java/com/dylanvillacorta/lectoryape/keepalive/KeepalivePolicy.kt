package com.dylanvillacorta.lectoryape.keepalive

internal enum class AccionPostNotificaciones {
    NO_APLICA,
    SOLICITAR_DIALOGO,
    ABRIR_AJUSTES_NOTIFICACIONES_APP
}

internal data class EstadoPostNotificaciones(
    val denegaciones: Int = 0,
    val rechazadoPermanentemente: Boolean = false
)

/**
 * Politica pura de decisiones para el ciclo de vida de `KeepaliveService` y el rebind del listener.
 * Sin dependencias de Android para permitir pruebas unitarias en la JVM.
 */
internal object KeepalivePolicy {

    /**
     * Indica si la actividad de configuracion debe solicitar iniciar el servicio en primer plano.
     */
    fun debeIniciarServicioDesdeUi(servicioActivo: Boolean): Boolean = !servicioActivo

    /**
     * Indica si el servicio en primer plano debe invocar `NotificationListenerService.requestRebind`
     * al arrancar.
     */
    fun debeSolicitarRebindAlArrancar(permisoNotificacionesActivo: Boolean): Boolean =
        permisoNotificacionesActivo

    /**
     * Indica si se debe invocar `requestRebind` respetando el permiso activo y una ventana de
     * enfriamiento para evitar bucles de rebind ante desconexiones o arranques repetidos.
     */
    fun debeSolicitarRebind(
        permisoNotificacionesActivo: Boolean,
        ahoraElapsedMs: Long,
        ultimoRebindElapsedMs: Long,
        cooldownMs: Long = REBIND_COOLDOWN_MS
    ): Boolean {
        if (!permisoNotificacionesActivo) return false
        if (ultimoRebindElapsedMs < 0L) return true
        return (ahoraElapsedMs - ultimoRebindElapsedMs) >= cooldownMs
    }

    /**
     * Indica si la app debe solicitar el permiso en tiempo de ejecucion `POST_NOTIFICATIONS`.
     * Aplica unicamente desde Android 13 (API 33) cuando el permiso aun no fue concedido.
     */
    fun debeSolicitarPermisoPostNotificaciones(
        sdkInt: Int,
        permisoConcedido: Boolean
    ): Boolean = sdkInt >= API_LEVEL_TIRAMISU && !permisoConcedido

    /**
     * Indica si debe mostrarse automaticamente el dialogo de `POST_NOTIFICATIONS` al abrir la UI.
     * Si el usuario ya lo rechazo al menos una vez, se evita quemar el ultimo intento automatico
     * y se deja la accion explicita desde el boton «Abrir ajustes».
     */
    fun debeSolicitarPermisoPostNotificacionesAlAbrir(
        sdkInt: Int,
        permisoConcedido: Boolean,
        estado: EstadoPostNotificaciones
    ): Boolean {
        if (!debeSolicitarPermisoPostNotificaciones(sdkInt, permisoConcedido)) return false
        return estado.denegaciones == 0 && !estado.rechazadoPermanentemente
    }

    /**
     * Decide si pulsar «Abrir ajustes» para `POST_NOTIFICATIONS` debe lanzar el dialogo del sistema
     * o abrir los ajustes de notificaciones de la app (cuando ya fue rechazado dos veces).
     */
    fun decidirAccionPostNotificaciones(
        sdkInt: Int,
        permisoConcedido: Boolean,
        debeMostrarRationale: Boolean,
        estado: EstadoPostNotificaciones
    ): AccionPostNotificaciones {
        if (!debeSolicitarPermisoPostNotificaciones(sdkInt, permisoConcedido)) {
            return AccionPostNotificaciones.NO_APLICA
        }
        if (estado.rechazadoPermanentemente && !debeMostrarRationale) {
            return AccionPostNotificaciones.ABRIR_AJUSTES_NOTIFICACIONES_APP
        }
        return AccionPostNotificaciones.SOLICITAR_DIALOGO
    }

    /**
     * Actualiza el contador y estado de rechazo permanente tras `onRequestPermissionsResult`.
     */
    fun registrarResultadoPostNotificaciones(
        concedido: Boolean,
        huboRespuestaExplicita: Boolean,
        debeMostrarRationaleDespues: Boolean,
        estadoPrevio: EstadoPostNotificaciones
    ): EstadoPostNotificaciones {
        if (concedido) {
            return EstadoPostNotificaciones(denegaciones = 0, rechazadoPermanentemente = false)
        }
        if (!huboRespuestaExplicita) {
            return estadoPrevio
        }
        val nuevasDenegaciones = estadoPrevio.denegaciones + 1
        val permanente = !debeMostrarRationaleDespues && estadoPrevio.denegaciones >= 1
        return EstadoPostNotificaciones(
            denegaciones = nuevasDenegaciones,
            rechazadoPermanentemente = permanente
        )
    }

    /**
     * Indica si `startForeground` debe recibir explicitamente `foregroundServiceType`.
     * Obligatorio desde Android 14 (API 34) para servicios con `foregroundServiceType="specialUse"`.
     */
    fun requiereTipoEnStartForeground(sdkInt: Int): Boolean = sdkInt >= API_LEVEL_UPSIDE_DOWN_CAKE

    /**
     * Verifica si un componente figura habilitado en `Settings.Secure.ENABLED_NOTIFICATION_LISTENERS`.
     */
    fun estaHabilitadoEnListaPlana(
        enabledListeners: String?,
        packageName: String,
        serviceClassName: String
    ): Boolean {
        if (enabledListeners.isNullOrBlank()) return false
        return enabledListeners
            .split(':')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .any { entry -> coincideComponente(entry, packageName, serviceClassName) }
    }

    private fun coincideComponente(
        flattenedComponent: String,
        packageName: String,
        serviceClassName: String
    ): Boolean {
        val slashIndex = flattenedComponent.indexOf('/')
        if (slashIndex <= 0 || slashIndex >= flattenedComponent.lastIndex) return false
        val entryPackage = flattenedComponent.substring(0, slashIndex)
        val rawClass = flattenedComponent.substring(slashIndex + 1)
        if (entryPackage != packageName) return false
        val resolvedClass = if (rawClass.startsWith('.')) {
            entryPackage + rawClass
        } else {
            rawClass
        }
        return resolvedClass == serviceClassName
    }

    const val REBIND_COOLDOWN_MS = 30_000L
    private const val API_LEVEL_TIRAMISU = 33
    private const val API_LEVEL_UPSIDE_DOWN_CAKE = 34
}
