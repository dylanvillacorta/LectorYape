package com.dylanvillacorta.lectoryape.listener

import android.service.notification.StatusBarNotification

/**
 * Resultado explicito del procesamiento de una notificacion antes de decidir su limpieza.
 * En B10 sera devuelto tras guardar y confirmar la transaccion en Room.
 */
enum class ResultadoProcesamiento {
    CONFIRMADO,
    FALLIDO
}

/**
 * Punto de extension para procesar una notificacion escuchada antes de cancelarla.
 */
fun interface ProcesadorNotificacion {
    fun procesar(sbn: StatusBarNotification): ResultadoProcesamiento
}

/**
 * Decision pura sobre si una notificacion debe cancelarse o omitirse.
 */
sealed interface DecisionLimpieza {
    data object Cancelar : DecisionLimpieza
    data class Omitir(val motivo: String) : DecisionLimpieza
}

/**
 * Politica pura y flujo de limpieza de notificaciones para Yape.
 * No depende de APIs de cancelacion del framework para poder probarse en JVM.
 */
object LimpiadorNotificaciones {

    fun esPaqueteEscuchado(
        packageName: String?,
        yapePackageName: String,
        allowShell: Boolean
    ): Boolean {
        if (packageName == yapePackageName) {
            return true
        }
        return allowShell && packageName == NotificationLogFormatter.SHELL_PACKAGE_NAME
    }

    fun evaluarCancelacion(
        packageName: String?,
        yapePackageName: String,
        allowShell: Boolean,
        isOngoing: Boolean,
        isClearable: Boolean,
        key: String?,
        resultadoProcesamiento: ResultadoProcesamiento
    ): DecisionLimpieza {
        if (!esPaqueteEscuchado(packageName, yapePackageName, allowShell)) {
            return DecisionLimpieza.Omitir("paquete no escuchado: ${packageName ?: "<null>"}")
        }
        if (resultadoProcesamiento != ResultadoProcesamiento.CONFIRMADO) {
            return DecisionLimpieza.Omitir("procesamiento fallido")
        }
        if (isOngoing) {
            return DecisionLimpieza.Omitir("notificacion en curso (isOngoing=true)")
        }
        if (!isClearable) {
            return DecisionLimpieza.Omitir("notificacion no descartable (isClearable=false)")
        }
        if (key.isNullOrBlank()) {
            return DecisionLimpieza.Omitir("key nula o vacia")
        }
        return DecisionLimpieza.Cancelar
    }

    /**
     * Ejecuta el flujo completo: filtra por paquete, procesa, y solo tras confirmar
     * y validar que es descartable invoca [alCancelar] con la key.
     */
    fun procesarYLimpiar(
        packageName: String?,
        yapePackageName: String,
        allowShell: Boolean,
        isOngoing: Boolean,
        isClearable: Boolean,
        key: String?,
        procesar: () -> ResultadoProcesamiento,
        alCancelar: (String) -> Unit,
        alOmitir: (String) -> Unit
    ) {
        if (!esPaqueteEscuchado(packageName, yapePackageName, allowShell)) {
            alOmitir("paquete no escuchado: ${packageName ?: "<null>"}")
            return
        }

        val resultado = try {
            procesar()
        } catch (_: Exception) {
            ResultadoProcesamiento.FALLIDO
        }

        when (
            val decision = evaluarCancelacion(
                packageName = packageName,
                yapePackageName = yapePackageName,
                allowShell = allowShell,
                isOngoing = isOngoing,
                isClearable = isClearable,
                key = key,
                resultadoProcesamiento = resultado
            )
        ) {
            DecisionLimpieza.Cancelar -> alCancelar(key!!)
            is DecisionLimpieza.Omitir -> alOmitir(decision.motivo)
        }
    }
}
