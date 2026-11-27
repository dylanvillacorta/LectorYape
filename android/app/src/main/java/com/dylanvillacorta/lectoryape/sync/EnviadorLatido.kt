package com.dylanvillacorta.lectoryape.sync

import android.content.Context
import android.util.Log
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.EstadoUltimoLatido
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import com.dylanvillacorta.lectoryape.net.ClienteLectorYapeHttp
import com.dylanvillacorta.lectoryape.net.ClienteServidor
import com.dylanvillacorta.lectoryape.net.Latido
import com.dylanvillacorta.lectoryape.net.ResultadoLatido
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Reglas puras para decidir si se envia el latido y construir su payload.
 */
object PoliticaLatido {
    const val INTERVALO_LATIDO_MS = 5L * 60L * 1000L
    const val RETARDO_INICIAL_MS = 2_000L

    fun debeEnviarLatido(urlServidor: String?, tokenApp: String?): Boolean {
        return !urlServidor.isNullOrBlank() && !tokenApp.isNullOrBlank()
    }

    fun construirLatido(
        deviceId: String,
        versionApp: String,
        pendientes: Int,
        permisoNotificaciones: Boolean
    ): Latido {
        return Latido(
            deviceId = deviceId,
            versionApp = versionApp,
            pendientes = pendientes.coerceAtLeast(0),
            permisoNotificaciones = permisoNotificaciones
        )
    }
}

/**
 * Abstraccion de configuracion para probar el enviador de latidos en la JVM.
 */
interface ConfiguracionLatido {
    fun obtenerUrlServidor(): String?
    fun obtenerTokenApp(): String?
    fun obtenerDeviceId(): String
    fun guardarResultadoUltimoLatido(
        estado: EstadoUltimoLatido,
        detalle: String,
        ocurridoEnMs: Long
    )
}

fun interface ContadorPendientesLatido {
    suspend fun contarPendientes(): Int
}

fun interface VerificadorPermisoLatido {
    fun tienePermiso(): Boolean
}

interface RegistradorLatido {
    fun info(mensaje: String)
    fun warn(mensaje: String)
}

sealed interface ResultadoCicloLatido {
    data object OmitidoSinConfiguracion : ResultadoCicloLatido
    data class Enviado(
        val estado: EstadoUltimoLatido,
        val detalle: String,
        val ocurridoEnMs: Long
    ) : ResultadoCicloLatido
}

/**
 * Envia latidos periodicos a `POST /v1/latidos` sin reintentos ni backoff:
 * si un latido falla, el siguiente ciclo lo sustituye.
 */
class EnviadorLatido(
    private val configuracion: ConfiguracionLatido,
    private val cliente: ClienteServidor,
    private val contadorPendientes: ContadorPendientesLatido,
    private val verificadorPermiso: VerificadorPermisoLatido,
    private val reloj: RelojPublicador = RelojPublicador { System.currentTimeMillis() },
    private val registrador: RegistradorLatido = RegistradorLogcat
) {

    suspend fun enviarUnaVez(versionApp: String): ResultadoCicloLatido {
        return try {
            val urlBase = configuracion.obtenerUrlServidor()?.trim()
            val token = configuracion.obtenerTokenApp()?.trim()
            if (!PoliticaLatido.debeEnviarLatido(urlBase, token)) {
                return ResultadoCicloLatido.OmitidoSinConfiguracion
            }

            val pendientes = contadorPendientes.contarPendientes()
            val permisoNotificaciones = verificadorPermiso.tienePermiso()
            val latido = PoliticaLatido.construirLatido(
                deviceId = configuracion.obtenerDeviceId(),
                versionApp = versionApp,
                pendientes = pendientes,
                permisoNotificaciones = permisoNotificaciones
            )

            when (val resultado = cliente.enviarLatido(urlBase!!, token!!, latido)) {
                ResultadoLatido.Ok -> {
                    val detalle =
                        "Latido OK (pendientes=${latido.pendientes}, permiso=${latido.permisoNotificaciones})"
                    registrador.info(detalle)
                    registrarResultado(EstadoUltimoLatido.EXITO, detalle)
                }
                is ResultadoLatido.ErrorTransitorio -> {
                    val prefijo = resultado.codigoHttp?.let { " HTTP $it" } ?: ""
                    val detalle = "Latido fallido (transitorio$prefijo): ${resultado.motivo}"
                    registrador.warn(detalle)
                    registrarResultado(EstadoUltimoLatido.ERROR, detalle)
                }
                is ResultadoLatido.ErrorPermanente -> {
                    val prefijo = if (resultado.codigoHttp > 0) "HTTP ${resultado.codigoHttp}: " else ""
                    val detalle = "Latido rechazado: $prefijo${resultado.detail}"
                    registrador.warn(detalle)
                    registrarResultado(EstadoUltimoLatido.ERROR, detalle)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            val detalle = "Error inesperado al enviar latido: ${ex.javaClass.simpleName}"
            registrador.warn(detalle)
            registrarResultado(EstadoUltimoLatido.ERROR, detalle)
        }
    }

    /**
     * Bucle cooperativo ligado al CoroutineScope del servicio. Usa `delay` para respetar Doze
     * sin alarmas exactas ni wakelocks.
     */
    suspend fun ejecutarBucle(
        versionApp: String,
        intervaloMs: Long = PoliticaLatido.INTERVALO_LATIDO_MS,
        retardoInicialMs: Long = PoliticaLatido.RETARDO_INICIAL_MS
    ) {
        require(intervaloMs > 0L) { "El intervalo de latido debe ser positivo" }
        require(retardoInicialMs >= 0L) { "El retardo inicial no puede ser negativo" }

        if (retardoInicialMs > 0L) {
            delay(retardoInicialMs)
        }
        while (currentCoroutineContext().isActive) {
            enviarUnaVez(versionApp)
            delay(intervaloMs)
        }
    }

    private fun registrarResultado(
        estado: EstadoUltimoLatido,
        detalle: String
    ): ResultadoCicloLatido.Enviado {
        val ahora = reloj.ahoraMs()
        configuracion.guardarResultadoUltimoLatido(
            estado = estado,
            detalle = detalle,
            ocurridoEnMs = ahora
        )
        return ResultadoCicloLatido.Enviado(
            estado = estado,
            detalle = detalle,
            ocurridoEnMs = ahora
        )
    }

    private object RegistradorLogcat : RegistradorLatido {
        override fun info(mensaje: String) {
            Log.i(LOG_TAG, mensaje)
        }

        override fun warn(mensaje: String) {
            Log.w(LOG_TAG, mensaje)
        }
    }

    companion object {
        const val LOG_TAG = "LectorYape"

        fun desdeContexto(
            context: Context,
            verificadorPermiso: VerificadorPermisoLatido
        ): EnviadorLatido {
            val appContext = context.applicationContext
            val configLocal = ConfiguracionLocal(appContext)
            val dao = LectorYapeDatabase.getInstance(appContext).pagoDao()
            val configAdaptador = object : ConfiguracionLatido {
                override fun obtenerUrlServidor(): String? = configLocal.obtenerUrlServidor()
                override fun obtenerTokenApp(): String? = configLocal.obtenerTokenApp()
                override fun obtenerDeviceId(): String = configLocal.obtenerDeviceId()
                override fun guardarResultadoUltimoLatido(
                    estado: EstadoUltimoLatido,
                    detalle: String,
                    ocurridoEnMs: Long
                ) {
                    configLocal.guardarResultadoUltimoLatido(estado, detalle, ocurridoEnMs)
                }
            }
            return EnviadorLatido(
                configuracion = configAdaptador,
                cliente = ClienteLectorYapeHttp.instanciaCompartida(),
                contadorPendientes = ContadorPendientesLatido {
                    dao.contarPorEstado(EstadoPago.PENDIENTE)
                },
                verificadorPermiso = verificadorPermiso
            )
        }
    }
}
