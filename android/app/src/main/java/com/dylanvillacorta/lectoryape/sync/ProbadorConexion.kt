package com.dylanvillacorta.lectoryape.sync

import android.content.Context
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.EstadoPruebaConexion
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import com.dylanvillacorta.lectoryape.data.ResultadoPruebaConexion
import com.dylanvillacorta.lectoryape.net.ClienteLectorYapeHttp
import com.dylanvillacorta.lectoryape.net.ClienteServidor
import com.dylanvillacorta.lectoryape.net.Latido
import com.dylanvillacorta.lectoryape.net.ResultadoLatido
import com.dylanvillacorta.lectoryape.net.ResultadoSalud
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Abstraccion de configuracion para probar la conexion desde JVM sin Context Android.
 */
interface ConfiguracionPruebaConexion {
    fun obtenerUrlServidor(): String?
    fun obtenerTokenApp(): String?
    fun obtenerDeviceId(): String
    fun guardarResultadoPruebaConexion(
        estado: EstadoPruebaConexion,
        detalle: String,
        probadoEnMs: Long
    )
}

/**
 * Proveedor del numero de pagos pendientes para incluirlo en el latido de prueba.
 */
fun interface ContadorPendientesPrueba {
    suspend fun contarPendientes(): Int
}

/**
 * Ejecuta una prueba manual de conexion (GET /health seguido de POST /v1/latidos)
 * usando timeouts cortos y persiste el resultado en data sin exponer net a ui.
 */
class ProbadorConexion(
    private val configuracion: ConfiguracionPruebaConexion,
    private val cliente: ClienteServidor,
    private val contadorPendientes: ContadorPendientesPrueba,
    private val reloj: RelojPublicador = RelojPublicador { System.currentTimeMillis() }
) {

    suspend fun probar(
        permisoNotificaciones: Boolean,
        versionApp: String
    ): ResultadoPruebaConexion {
        configuracion.guardarResultadoPruebaConexion(
            estado = EstadoPruebaConexion.EN_PROGRESO,
            detalle = "Probando conexión con el servidor...",
            probadoEnMs = reloj.ahoraMs()
        )

        return try {
            val urlBase = configuracion.obtenerUrlServidor()?.trim()
            val token = configuracion.obtenerTokenApp()?.trim()
            if (urlBase.isNullOrEmpty() || token.isNullOrEmpty()) {
                return registrarResultado(
                    estado = EstadoPruebaConexion.ERROR,
                    detalle = "Configura la URL del servidor y el token antes de probar."
                )
            }

            when (val salud = cliente.verificarSalud(urlBase)) {
                ResultadoSalud.Ok -> Unit
                is ResultadoSalud.ErrorTransitorio -> {
                    val prefijo = salud.codigoHttp?.let { "HTTP $it: " } ?: ""
                    return registrarResultado(
                        estado = EstadoPruebaConexion.ERROR,
                        detalle = "GET /health falló: $prefijo${salud.motivo}"
                    )
                }
                is ResultadoSalud.ErrorPermanente -> {
                    val prefijo = if (salud.codigoHttp > 0) "HTTP ${salud.codigoHttp}: " else ""
                    return registrarResultado(
                        estado = EstadoPruebaConexion.ERROR,
                        detalle = "GET /health falló: $prefijo${salud.detail}"
                    )
                }
            }

            val pendientes = contadorPendientes.contarPendientes()
            val latido = Latido(
                deviceId = configuracion.obtenerDeviceId(),
                versionApp = versionApp,
                pendientes = pendientes,
                permisoNotificaciones = permisoNotificaciones
            )

            when (val resultadoLatido = cliente.enviarLatido(urlBase, token, latido)) {
                ResultadoLatido.Ok -> {
                    registrarResultado(
                        estado = EstadoPruebaConexion.EXITO,
                        detalle = "Conexión exitosa (GET /health y POST /v1/latidos OK)"
                    )
                }
                is ResultadoLatido.ErrorTransitorio -> {
                    val prefijo = resultadoLatido.codigoHttp?.let { "HTTP $it: " } ?: ""
                    registrarResultado(
                        estado = EstadoPruebaConexion.ERROR,
                        detalle = "GET /health OK, pero POST /v1/latidos falló: $prefijo${resultadoLatido.motivo}"
                    )
                }
                is ResultadoLatido.ErrorPermanente -> {
                    val prefijo = if (resultadoLatido.codigoHttp > 0) {
                        "HTTP ${resultadoLatido.codigoHttp}: "
                    } else {
                        ""
                    }
                    registrarResultado(
                        estado = EstadoPruebaConexion.ERROR,
                        detalle = "GET /health OK, pero POST /v1/latidos fue rechazado: $prefijo${resultadoLatido.detail}"
                    )
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            registrarResultado(
                estado = EstadoPruebaConexion.ERROR,
                detalle = "Error inesperado al probar conexión: ${ex.javaClass.simpleName}"
            )
        }
    }

    private fun registrarResultado(
        estado: EstadoPruebaConexion,
        detalle: String
    ): ResultadoPruebaConexion {
        val ahora = reloj.ahoraMs()
        configuracion.guardarResultadoPruebaConexion(
            estado = estado,
            detalle = detalle,
            probadoEnMs = ahora
        )
        return ResultadoPruebaConexion(
            estado = estado,
            detalle = detalle,
            probadoEnMs = ahora
        )
    }

    companion object {
        private const val TIMEOUT_CONEXION_SEGUNDOS = 5L
        private const val TIMEOUT_LLAMADA_SEGUNDOS = 8L

        private val clienteCortoCompartido: ClienteLectorYapeHttp by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            val httpCorto = ClienteLectorYapeHttp.okHttpCompartido.newBuilder()
                .connectTimeout(TIMEOUT_CONEXION_SEGUNDOS, TimeUnit.SECONDS)
                .readTimeout(TIMEOUT_CONEXION_SEGUNDOS, TimeUnit.SECONDS)
                .writeTimeout(TIMEOUT_CONEXION_SEGUNDOS, TimeUnit.SECONDS)
                .callTimeout(TIMEOUT_LLAMADA_SEGUNDOS, TimeUnit.SECONDS)
                .build()
            ClienteLectorYapeHttp(httpClient = httpCorto)
        }

        fun desdeContexto(context: Context): ProbadorConexion {
            val appContext = context.applicationContext
            val configLocal = ConfiguracionLocal(appContext)
            val dao = LectorYapeDatabase.getInstance(appContext).pagoDao()
            val configAdaptador = object : ConfiguracionPruebaConexion {
                override fun obtenerUrlServidor(): String? = configLocal.obtenerUrlServidor()
                override fun obtenerTokenApp(): String? = configLocal.obtenerTokenApp()
                override fun obtenerDeviceId(): String = configLocal.obtenerDeviceId()
                override fun guardarResultadoPruebaConexion(
                    estado: EstadoPruebaConexion,
                    detalle: String,
                    probadoEnMs: Long
                ) {
                    configLocal.guardarResultadoPruebaConexion(estado, detalle, probadoEnMs)
                }
            }
            return ProbadorConexion(
                configuracion = configAdaptador,
                cliente = clienteCortoCompartido,
                contadorPendientes = ContadorPendientesPrueba {
                    dao.contarPorEstado(EstadoPago.PENDIENTE)
                }
            )
        }
    }
}
