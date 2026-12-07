package com.dylanvillacorta.lectoryape.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.dylanvillacorta.lectoryape.R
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

    override suspend fun getForegroundInfo(): ForegroundInfo {
        asegurarCanalExistente(applicationContext)
        val notification = Notification.Builder(applicationContext, CHANNEL_ID_KEEPALIVE)
            .setContentTitle(applicationContext.getString(R.string.keepalive_notification_title))
            .setContentText(applicationContext.getString(R.string.keepalive_notification_text))
            .setSmallIcon(R.drawable.ic_keepalive_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
        return ForegroundInfo(NOTIFICATION_ID_PUBLICADOR, notification)
    }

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
        private const val CHANNEL_ID_KEEPALIVE = "lectoryape_keepalive"
        private const val NOTIFICATION_ID_PUBLICADOR = 1002

        private fun asegurarCanalExistente(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID_KEEPALIVE) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID_KEEPALIVE,
                context.getString(R.string.keepalive_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.keepalive_channel_description)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }
}
