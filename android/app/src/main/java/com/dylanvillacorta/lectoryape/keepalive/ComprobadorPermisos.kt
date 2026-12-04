package com.dylanvillacorta.lectoryape.keepalive

/**
 * Requisitos operativos necesarios para que LectorYape capture y publique pagos sin perdidas.
 */
enum class RequisitoFaltante {
    ACCESO_NOTIFICACIONES,
    PERMISO_POST_NOTIFICATIONS,
    EXENCION_BATERIA,
    SERVICIO_ACTIVO,
    CONFIGURACION_SERVIDOR
}

/**
 * Instantanea pura de los estados del sistema necesarios para evaluar requisitos faltantes.
 */
data class EstadoSistemaPermisos(
    val sdkInt: Int,
    val accesoNotificaciones: Boolean,
    val permisoPostNotificaciones: Boolean,
    val exencionBateria: Boolean,
    val servicioActivo: Boolean,
    val urlServidor: String?,
    val tokenApp: String?
)

/**
 * Comprobador puro y testeable en JVM que determina que permisos, servicios o ajustes
 * faltan activar en el equipo y construye el texto de la notificacion fija de `KeepaliveService`.
 */
object ComprobadorPermisos {

    fun evaluarFaltantes(estado: EstadoSistemaPermisos): List<RequisitoFaltante> {
        val faltantes = ArrayList<RequisitoFaltante>(RequisitoFaltante.entries.size)
        if (!estado.accesoNotificaciones) {
            faltantes.add(RequisitoFaltante.ACCESO_NOTIFICACIONES)
        }
        if (KeepalivePolicy.debeSolicitarPermisoPostNotificaciones(
                sdkInt = estado.sdkInt,
                permisoConcedido = estado.permisoPostNotificaciones
            )
        ) {
            faltantes.add(RequisitoFaltante.PERMISO_POST_NOTIFICATIONS)
        }
        if (!estado.exencionBateria) {
            faltantes.add(RequisitoFaltante.EXENCION_BATERIA)
        }
        if (!estado.servicioActivo) {
            faltantes.add(RequisitoFaltante.SERVICIO_ACTIVO)
        }
        if (estado.urlServidor.isNullOrBlank() || estado.tokenApp.isNullOrBlank()) {
            faltantes.add(RequisitoFaltante.CONFIGURACION_SERVIDOR)
        }
        return faltantes
    }

    fun construirTextoNotificacion(
        faltantes: List<RequisitoFaltante>,
        textoNormal: String,
        formatearFaltantes: (String) -> String,
        nombreRequisito: (RequisitoFaltante) -> String
    ): String {
        if (faltantes.isEmpty()) {
            return textoNormal
        }
        val resumen = faltantes.joinToString(separator = ", ") { nombreRequisito(it) }
        return formatearFaltantes(resumen)
    }
}
