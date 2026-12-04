package com.dylanvillacorta.lectoryape.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import com.dylanvillacorta.lectoryape.data.PagoDao
import com.dylanvillacorta.lectoryape.net.ClienteLectorYapeHttp

/**
 * Worker de WorkManager encargado de publicar los pagos pendientes almacenados en Room.
 * Nunca registra el token de la aplicacion en Logcat.
 */
class PublicadorPagosWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val dao = LectorYapeDatabase.getInstance(applicationContext).pagoDao()
        val configLocal = ConfiguracionLocal(applicationContext)
        val publicador = PublicadorPagos(
            repositorio = RepositorioRoomPublicador(dao, configLocal),
            configuracion = AdaptadorConfiguracionPublicador(configLocal),
            cliente = ClienteLectorYapeHttp.instanciaCompartida()
        )

        return when (val resultado = publicador.publicarPendientes()) {
            ResultadoCicloPublicacion.SinConfiguracion -> {
                Log.i(LOG_TAG, "Publicador omitido: falta URL del servidor o token")
                Result.success()
            }
            is ResultadoCicloPublicacion.Completado -> {
                if (resultado.publicados > 0 || resultado.erroresPermanentes > 0) {
                    Log.i(
                        LOG_TAG,
                        "Ciclo de publicacion finalizado: publicados=${resultado.publicados}, " +
                            "erroresPermanentes=${resultado.erroresPermanentes}"
                    )
                }
                Result.success()
            }
            is ResultadoCicloPublicacion.Reintentar -> {
                Log.w(LOG_TAG, "Error transitorio al publicar; programando reintento: ${resultado.motivo}")
                Result.retry()
            }
        }
    }

    private class RepositorioRoomPublicador(
        private val dao: PagoDao,
        private val config: ConfiguracionLocal
    ) : RepositorioPagosPublicador {

        override suspend fun obtenerPendientesOrdenados(): List<PagoPendiente> {
            return dao.obtenerPorEstadoOrdenado(EstadoPago.PENDIENTE).map { entity ->
                PagoPendiente(
                    clave = entity.clave,
                    notifKey = entity.notifKey,
                    postTime = entity.postTime,
                    remitente = entity.remitente,
                    monto = entity.monto,
                    codigo = entity.codigo,
                    esquema = entity.esquema,
                    textoCrudo = entity.textoCrudo
                )
            }
        }

        override suspend fun marcarPublicado(clave: String, seqServidor: Long, publicadoEnMs: Long) {
            dao.marcarPublicado(
                clave = clave,
                seqServidor = seqServidor,
                publicadoEn = publicadoEnMs
            )
        }

        override suspend fun registrarErrorPermanente(
            clave: String,
            codigoHttp: Int,
            detalle: String,
            ocurridoEnMs: Long
        ) {
            Log.e(
                LOG_TAG,
                "Error permanente HTTP $codigoHttp al publicar clave=$clave: $detalle"
            )
            config.guardarUltimoErrorPublicacion(
                clavePago = clave,
                codigoHttp = codigoHttp,
                detalle = detalle,
                ocurridoEnMs = ocurridoEnMs
            )
        }

        override suspend fun limpiarErrorSiCorresponde(clave: String) {
            val ultimo = config.obtenerUltimoErrorPublicacion()
            if (ultimo != null && ultimo.clavePago == clave) {
                config.limpiarUltimoErrorPublicacion()
            }
        }
    }

    private class AdaptadorConfiguracionPublicador(
        private val config: ConfiguracionLocal
    ) : ConfiguracionPublicador {
        override fun obtenerUrlServidor(): String? = config.obtenerUrlServidor()
        override fun obtenerTokenApp(): String? = config.obtenerTokenApp()
        override fun obtenerDeviceId(): String = config.obtenerDeviceId()
    }

    companion object {
        private const val LOG_TAG = "LectorYapeSync"
    }
}
