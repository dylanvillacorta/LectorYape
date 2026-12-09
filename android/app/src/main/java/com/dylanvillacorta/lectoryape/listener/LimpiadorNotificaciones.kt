package com.dylanvillacorta.lectoryape.listener

import android.service.notification.StatusBarNotification
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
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
    const val RETRASO_CANCELACION_MS = ConfiguracionLocal.RETRASO_CANCELACION_DEFAULT_MS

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
    private val programadas = HashMap<IdentidadNotificacion, Job>()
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
     * Cancela una espera pendiente de limpieza cuando la notificacion ya fue retirada
     * manualmente por el usuario o reemplazada antes de cumplirse los 10 segundos.
     */
    fun cancelarEspera(key: String?, postTime: Long) {
        if (key.isNullOrBlank()) return
        val identidad = IdentidadNotificacion(key = key, postTime = postTime)
        val job = synchronized(stateLock) {
            programadas.remove(identidad)
        }
        job?.cancel()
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
        retrasoMs: Long = ConfiguracionLocal.RETRASO_CANCELACION_DEFAULT_MS,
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
        val stripeLock = stripes[(key.hashCode() and Int.MAX_VALUE) % stripes.size]
        var debeProgramar = false
        val jobsReemplazados = mutableListOf<Job>()

        synchronized(stripeLock) {
            val yaGestionada = synchronized(stateLock) {
                canceladasRecientes.containsKey(identidad) || programadas.containsKey(identidad)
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
                        synchronized(stateLock) {
                            removerPendientesPorKeyLocked(key, excluir = null, destino = jobsReemplazados)
                        }
                        if (alCancelar(it)) {
                            synchronized(stateLock) {
                                canceladasRecientes[identidad] = true
                            }
                        }
                    } else {
                        debeProgramar = true
                    }
                },
                alOmitir = alOmitir
            )
        }

        jobsReemplazados.forEach { it.cancel() }

        if (debeProgramar) {
            lateinit var job: Job
            val jobsPreviosKey = mutableListOf<Job>()
            job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    delay(retrasoMs)
                    val cancelacionExitosa = alCancelar(key)
                    synchronized(stateLock) {
                        if (cancelacionExitosa) {
                            canceladasRecientes[identidad] = true
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                }
            }
            synchronized(stateLock) {
                removerPendientesPorKeyLocked(key, excluir = identidad, destino = jobsPreviosKey)
                programadas[identidad] = job
            }
            job.invokeOnCompletion {
                synchronized(stateLock) {
                    if (programadas[identidad] === job) {
                        programadas.remove(identidad)
                    }
                }
            }
            jobsPreviosKey.forEach { it.cancel() }
            job.start()
        }
    }

    private fun removerPendientesPorKeyLocked(
        key: String,
        excluir: IdentidadNotificacion?,
        destino: MutableList<Job>
    ) {
        val it = programadas.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.key.key == key && entry.key != excluir) {
                destino.add(entry.value)
                it.remove()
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
