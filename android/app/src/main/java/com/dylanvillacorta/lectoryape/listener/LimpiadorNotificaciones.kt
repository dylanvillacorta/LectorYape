package com.dylanvillacorta.lectoryape.listener

import android.service.notification.StatusBarNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

    const val FLAG_GROUP_SUMMARY = 0x00000200
    const val RETRASO_CANCELACION_MS = 10_000L

    fun esResumenDeGrupo(flags: Int): Boolean {
        return (flags and FLAG_GROUP_SUMMARY) != 0
    }

    fun evaluarOmisionPrevia(
        flags: Int,
        isGroupSummary: Boolean = esResumenDeGrupo(flags),
        title: CharSequence?,
        text: CharSequence?,
        bigText: CharSequence?
    ): String? {
        if (isGroupSummary || esResumenDeGrupo(flags)) {
            return "resumen de grupo (FLAG_GROUP_SUMMARY)"
        }
        if (!tieneTextoVisible(title) && !tieneTextoVisible(text) && !tieneTextoVisible(bigText)) {
            return "notificacion sin titulo ni texto ni bigText"
        }
        return null
    }

    private fun tieneTextoVisible(value: CharSequence?): Boolean {
        if (value == null) return false
        return try {
            value.toString().trim().isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    fun esPaqueteEscuchado(
        packageName: String?,
        yapePackageName: String,
        allowShell: Boolean
    ): Boolean {
        if (packageName.isNullOrBlank()) {
            return false
        }
        if (yapePackageName.isNotBlank() && packageName == yapePackageName) {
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

/**
 * Coordina el procesamiento y la limpieza para evitar ejecuciones concurrentes o doble
 * cancelacion de la misma instancia `(key, postTime)` entre `onNotificationPosted` y
 * `onListenerConnected`.
 */
internal class CoordinadorLimpieza(private val maxRecientes: Int = 256) {

    init {
        require(maxRecientes > 0) { "maxRecientes debe ser positivo" }
    }

    private data class IdentidadNotificacion(val key: String, val postTime: Long)

    private val stripes = Array(16) { Any() }
    private val stateLock = Any()
    private val programadas = HashSet<IdentidadNotificacion>()
    private val canceladasRecientes = object : LinkedHashMap<IdentidadNotificacion, Boolean>(
        maxRecientes,
        0.75f,
        false
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<IdentidadNotificacion, Boolean>?): Boolean {
            return size > maxRecientes
        }
    }

    /**
     * Procesa la notificacion de inmediato (guardar en Room y encolar publicacion) y, solo tras
     * confirmar el guardado, programa la cancelacion en [scope] tras [retrasoMs] sin bloquear el
     * hilo actual ni retener el bloqueo de stripe durante la espera.
     */
    fun procesarYProgramarLimpieza(
        packageName: String?,
        yapePackageName: String,
        allowShell: Boolean,
        isOngoing: Boolean,
        isClearable: Boolean,
        key: String?,
        postTime: Long,
        scope: CoroutineScope,
        retrasoMs: Long = LimpiadorNotificaciones.RETRASO_CANCELACION_MS,
        procesar: () -> ResultadoProcesamiento,
        alCancelar: (String) -> Boolean,
        alOmitir: (String) -> Unit
    ) {
        if (!LimpiadorNotificaciones.esPaqueteEscuchado(packageName, yapePackageName, allowShell)) {
            alOmitir("paquete no escuchado: ${packageName ?: "<null>"}")
            return
        }

        if (key.isNullOrBlank()) {
            LimpiadorNotificaciones.procesarYLimpiar(
                packageName = packageName,
                yapePackageName = yapePackageName,
                allowShell = allowShell,
                isOngoing = isOngoing,
                isClearable = isClearable,
                key = key,
                procesar = procesar,
                alCancelar = { alCancelar(it) },
                alOmitir = alOmitir
            )
            return
        }

        val identidad = IdentidadNotificacion(key = key, postTime = postTime)
        val stripeLock = stripes[(identidad.hashCode() and Int.MAX_VALUE) % stripes.size]
        var debeProgramar = false

        synchronized(stripeLock) {
            val yaGestionada = synchronized(stateLock) {
                canceladasRecientes.containsKey(identidad) || programadas.contains(identidad)
            }
            if (yaGestionada) {
                alOmitir("notificacion ya procesada o con cancelacion programada")
                return
            }

            LimpiadorNotificaciones.procesarYLimpiar(
                packageName = packageName,
                yapePackageName = yapePackageName,
                allowShell = allowShell,
                isOngoing = isOngoing,
                isClearable = isClearable,
                key = key,
                procesar = procesar,
                alCancelar = {
                    if (retrasoMs <= 0L) {
                        if (alCancelar(it)) {
                            synchronized(stateLock) {
                                canceladasRecientes[identidad] = true
                            }
                        }
                    } else {
                        synchronized(stateLock) {
                            programadas.add(identidad)
                        }
                        debeProgramar = true
                    }
                },
                alOmitir = alOmitir
            )
        }

        if (debeProgramar) {
            val job = scope.launch {
                delay(retrasoMs)
                val cancelacionExitosa = alCancelar(key)
                synchronized(stateLock) {
                    if (cancelacionExitosa) {
                        canceladasRecientes[identidad] = true
                    }
                }
            }
            job.invokeOnCompletion {
                synchronized(stateLock) {
                    programadas.remove(identidad)
                }
            }
        }
    }

    fun procesarYLimpiar(
        packageName: String?,
        yapePackageName: String,
        allowShell: Boolean,
        isOngoing: Boolean,
        isClearable: Boolean,
        key: String?,
        postTime: Long,
        procesar: () -> ResultadoProcesamiento,
        alCancelar: (String) -> Boolean,
        alOmitir: (String) -> Unit
    ) {
        if (!LimpiadorNotificaciones.esPaqueteEscuchado(packageName, yapePackageName, allowShell)) {
            alOmitir("paquete no escuchado: ${packageName ?: "<null>"}")
            return
        }

        if (key.isNullOrBlank()) {
            LimpiadorNotificaciones.procesarYLimpiar(
                packageName = packageName,
                yapePackageName = yapePackageName,
                allowShell = allowShell,
                isOngoing = isOngoing,
                isClearable = isClearable,
                key = key,
                procesar = procesar,
                alCancelar = { alCancelar(it) },
                alOmitir = alOmitir
            )
            return
        }

        val identidad = IdentidadNotificacion(key = key, postTime = postTime)
        val stripeLock = stripes[(identidad.hashCode() and Int.MAX_VALUE) % stripes.size]

        synchronized(stripeLock) {
            val yaCancelada = synchronized(stateLock) { canceladasRecientes.containsKey(identidad) }
            if (yaCancelada) {
                alOmitir("notificacion ya procesada y cancelada recientemente")
                return
            }

            var cancelacionExitosa = false
            LimpiadorNotificaciones.procesarYLimpiar(
                packageName = packageName,
                yapePackageName = yapePackageName,
                allowShell = allowShell,
                isOngoing = isOngoing,
                isClearable = isClearable,
                key = key,
                procesar = procesar,
                alCancelar = { notifKey ->
                    cancelacionExitosa = alCancelar(notifKey)
                },
                alOmitir = alOmitir
            )

            if (cancelacionExitosa) {
                synchronized(stateLock) {
                    canceladasRecientes[identidad] = true
                }
            }
        }
    }
}
