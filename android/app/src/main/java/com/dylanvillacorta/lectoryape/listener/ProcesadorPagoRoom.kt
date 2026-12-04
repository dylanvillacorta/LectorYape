package com.dylanvillacorta.lectoryape.listener

import android.app.Notification
import android.service.notification.StatusBarNotification
import android.util.Log
import com.dylanvillacorta.lectoryape.BuildConfig
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.IdempotenciaPagos
import com.dylanvillacorta.lectoryape.data.PagoDao
import com.dylanvillacorta.lectoryape.data.PagoEntity
import com.dylanvillacorta.lectoryape.data.ResultadoGuardado
import com.dylanvillacorta.lectoryape.esquemas.CatalogoEsquemas
import com.dylanvillacorta.lectoryape.esquemas.CategoriaReconocimiento
import com.dylanvillacorta.lectoryape.esquemas.ReconocedorNotificaciones
import com.dylanvillacorta.lectoryape.listener.NotificationLogFormatter.LOG_TAG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Punto de enganche para que B11 encole el publicador tras confirmar el guardado de un pago.
 */
fun interface EncoladorPublicacion {
    fun encolar(clavePago: String)
}

/**
 * Procesador de notificaciones que reconoce el esquema del pago, calcula la clave de idempotencia,
 * persiste en Room con estado pendiente y solo confirma tras verificar la insercion.
 */
internal class ProcesadorPagoRoom(
    private val daoProvider: () -> PagoDao,
    private val configuracionProvider: () -> ConfiguracionLocal,
    private val reconocedor: ReconocedorNotificaciones = ReconocedorNotificaciones(),
    private val encoladorProvider: () -> EncoladorPublicacion = { EncoladorPublicacion {} },
    private val relojMs: () -> Long = { System.currentTimeMillis() },
    private val allowShell: Boolean = BuildConfig.ALLOW_SHELL_NOTIFICATIONS,
    private val logInfo: (String, String) -> Unit = { tag, msg -> Log.i(tag, msg) }
) : ProcesadorNotificacion {

    override fun procesar(sbn: StatusBarNotification): ResultadoProcesamiento {
        return try {
            val record = NotificationRecordExtractor.toLogRecord(sbn)

            val notifKey = sbn.key
            if (notifKey.isNullOrBlank()) {
                Log.w(LOG_TAG, "OMITIDA_ROOM: notifKey nula o vacia")
                return ResultadoProcesamiento.FALLIDO
            }

            val paqueteEvaluado = if (
                allowShell && sbn.packageName == NotificationLogFormatter.SHELL_PACKAGE_NAME
            ) {
                CatalogoEsquemas.PAQUETE_YAPE
            } else {
                sbn.packageName
            }

            val flags = sbn.notification?.flags ?: 0
            val reconocimiento = reconocedor.reconocer(
                paquete = paqueteEvaluado,
                titulo = record.title,
                texto = record.text,
                textoLargo = record.bigText,
                esResumenDeGrupo = (flags and Notification.FLAG_GROUP_SUMMARY) != 0
            )

            when (reconocimiento.categoria) {
                CategoriaReconocimiento.NO_ES_PAGO,
                CategoriaReconocimiento.RESUMEN_DE_GRUPO,
                CategoriaReconocimiento.VACIA,
                CategoriaReconocimiento.OTRO_PAQUETE -> {
                    logInfo(LOG_TAG, "OMITIDA_ROOM categoria=${reconocimiento.categoria.name} key=$notifKey")
                    return ResultadoProcesamiento.FALLIDO
                }
                CategoriaReconocimiento.RECONOCIDA,
                CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA -> Unit
            }

            NotificationLogFormatter.formatFullNotification(record, event = "POSTED")
                .forEach { line -> logInfo(LOG_TAG, line) }

            val deviceId = configuracionProvider().obtenerDeviceId()
            val clave = IdempotenciaPagos.calcularClave(
                deviceId = deviceId,
                notifKey = notifKey,
                postTime = record.postTimeMs
            )

            val etiquetaEsquema = when (reconocimiento.categoria) {
                CategoriaReconocimiento.RECONOCIDA ->
                    reconocimiento.esquemaId ?: CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA.name
                CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA ->
                    PagoEntity.ESQUEMA_PAQUETE_SIN_ESQUEMA
                else -> CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA.name
            }
            val codigoPersistido = if (etiquetaEsquema == CatalogoEsquemas.YAPE_PAGO_CON_CODIGO_V1.id) {
                reconocimiento.codigoSeguridad
            } else {
                null
            }

            val pago = PagoEntity(
                clave = clave,
                notifKey = notifKey,
                postTime = record.postTimeMs,
                remitente = reconocimiento.remitente,
                monto = reconocimiento.monto,
                codigo = codigoPersistido,
                esquema = etiquetaEsquema,
                textoCrudo = reconocimiento.textoCrudo,
                estado = EstadoPago.PENDIENTE,
                guardadoEn = relojMs()
            )

            val resultado = runBlocking(Dispatchers.IO) {
                daoProvider().guardarYConfirmar(pago)
            }

            when (resultado) {
                ResultadoGuardado.INSERTADO -> {
                    Log.i(
                        LOG_TAG,
                        "GUARDADO_ROOM clave=$clave esquema=$etiquetaEsquema " +
                            "remitente=${reconocimiento.remitente ?: "<null>"} " +
                            "monto=${reconocimiento.monto ?: "<null>"}"
                    )
                    runCatching {
                        encoladorProvider().encolar(clave)
                    }.onFailure { ex ->
                        Log.w(LOG_TAG, "Error en hook encoladorPublicacion para clave=$clave", ex)
                    }
                    ResultadoProcesamiento.CONFIRMADO
                }
                ResultadoGuardado.YA_EXISTIA -> {
                    Log.i(LOG_TAG, "DUPLICADO_ROOM clave=$clave esquema=$etiquetaEsquema; ya persistido")
                    ResultadoProcesamiento.CONFIRMADO
                }
                ResultadoGuardado.ERROR -> {
                    Log.e(LOG_TAG, "ERROR_ROOM clave=$clave; no se pudo confirmar el guardado")
                    ResultadoProcesamiento.FALLIDO
                }
            }
        } catch (ex: Exception) {
            Log.e(LOG_TAG, "Error al persistir pago en Room: ${ex.javaClass.simpleName}", ex)
            ResultadoProcesamiento.FALLIDO
        }
    }
}
