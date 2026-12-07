package com.dylanvillacorta.lectoryape.sync

import com.dylanvillacorta.lectoryape.net.ClienteServidor
import com.dylanvillacorta.lectoryape.net.FormateadorFechaIso
import com.dylanvillacorta.lectoryape.net.PagoNuevo
import com.dylanvillacorta.lectoryape.net.ResultadoEnvioPago

/**
 * Proyeccion minima de un pago pendiente necesario para publicarlo al servidor.
 */
data class PagoPendiente(
    val clave: String,
    val notifKey: String,
    val postTime: Long,
    val remitente: String?,
    val monto: String?,
    val codigo: String? = null,
    val esquema: String = "PAQUETE_SIN_ESQUEMA",
    val textoCrudo: String
)

/**
 * Abstraccion de persistencia para pruebas JVM puras del publicador.
 */
interface RepositorioPagosPublicador {
    suspend fun obtenerPendientesOrdenados(): List<PagoPendiente>
    suspend fun marcarPublicado(clave: String, seqServidor: Long, publicadoEnMs: Long)
    suspend fun registrarErrorPermanente(
        clave: String,
        codigoHttp: Int,
        detalle: String,
        ocurridoEnMs: Long
    )
    suspend fun limpiarErrorSiCorresponde(clave: String)
}

/**
 * Abstraccion de configuracion para el publicador.
 */
interface ConfiguracionPublicador {
    fun obtenerUrlServidor(): String?
    fun obtenerTokenApp(): String?
    fun obtenerDeviceId(): String
}

/**
 * Reloj inyectable para pruebas deterministas.
 */
fun interface RelojPublicador {
    fun ahoraMs(): Long
}

/**
 * Resultado de un ciclo de ejecucion del publicador.
 */
sealed interface ResultadoCicloPublicacion {
    data object SinConfiguracion : ResultadoCicloPublicacion
    data class Completado(
        val publicados: Int,
        val erroresPermanentes: Int
    ) : ResultadoCicloPublicacion
    data class Reintentar(val motivo: String) : ResultadoCicloPublicacion
}

/**
 * Logica pura de publicacion de pagos pendientes en orden de post_time.
 * - 201 o 200: marca publicado con seq_servidor y publicado_en.
 * - Error transitorio (red, timeout, 5xx, 429): detiene el ciclo y solicita reintento.
 * - Error permanente (4xx): deja el pago pendiente, registra el error y continua con los siguientes.
 * - Sin URL o token: no envia nada y termina con exito.
 */
class PublicadorPagos(
    private val repositorio: RepositorioPagosPublicador,
    private val configuracion: ConfiguracionPublicador,
    private val cliente: ClienteServidor,
    private val reloj: RelojPublicador = RelojPublicador { System.currentTimeMillis() }
) {

    suspend fun publicarPendientes(): ResultadoCicloPublicacion {
        val urlBase = configuracion.obtenerUrlServidor()?.trim()
        val token = configuracion.obtenerTokenApp()?.trim()
        if (urlBase.isNullOrEmpty() || token.isNullOrEmpty()) {
            return ResultadoCicloPublicacion.SinConfiguracion
        }

        val pendientes = repositorio.obtenerPendientesOrdenados()
        if (pendientes.isEmpty()) {
            return ResultadoCicloPublicacion.Completado(publicados = 0, erroresPermanentes = 0)
        }

        val deviceId = configuracion.obtenerDeviceId()
        var publicados = 0
        var erroresPermanentes = 0

        for (pago in pendientes) {
            val cuerpo = PagoNuevo(
                clave = pago.clave,
                deviceId = deviceId,
                notifKey = pago.notifKey,
                postTime = pago.postTime,
                pagadoEn = FormateadorFechaIso.aIso8601Lima(pago.postTime),
                remitente = pago.remitente?.takeIf { it.isNotBlank() },
                monto = pago.monto?.takeIf { it.isNotBlank() },
                codigo = pago.codigo?.takeIf { it.isNotBlank() },
                esquema = pago.esquema.takeIf { it.isNotBlank() } ?: "PAQUETE_SIN_ESQUEMA",
                textoCrudo = pago.textoCrudo
            )

            when (val resultado = cliente.enviarPago(urlBase, token, cuerpo)) {
                is ResultadoEnvioPago.Exito -> {
                    repositorio.marcarPublicado(
                        clave = pago.clave,
                        seqServidor = resultado.seq,
                        publicadoEnMs = reloj.ahoraMs()
                    )
                    repositorio.limpiarErrorSiCorresponde(pago.clave)
                    publicados++
                }
                is ResultadoEnvioPago.ErrorTransitorio -> {
                    return ResultadoCicloPublicacion.Reintentar(resultado.motivo)
                }
                is ResultadoEnvioPago.ErrorPermanente -> {
                    repositorio.registrarErrorPermanente(
                        clave = pago.clave,
                        codigoHttp = resultado.codigoHttp,
                        detalle = resultado.detail,
                        ocurridoEnMs = reloj.ahoraMs()
                    )
                    erroresPermanentes++
                }
            }
        }

        return ResultadoCicloPublicacion.Completado(
            publicados = publicados,
            erroresPermanentes = erroresPermanentes
        )
    }
}
