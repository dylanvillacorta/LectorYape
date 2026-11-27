package com.dylanvillacorta.lectoryape.listener

import android.service.notification.StatusBarNotification
import android.util.Log
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.IdempotenciaPagos
import com.dylanvillacorta.lectoryape.data.PagoDao
import com.dylanvillacorta.lectoryape.data.PagoEntity
import com.dylanvillacorta.lectoryape.data.ParserPagoYape
import com.dylanvillacorta.lectoryape.data.ResultadoGuardado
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
 * Procesador de notificaciones que extrae datos del pago, calcula la clave de idempotencia,
 * persiste en Room con estado pendiente y solo confirma tras verificar la insercion.
 */
internal class ProcesadorPagoRoom(
    private val daoProvider: () -> PagoDao,
    private val configuracionProvider: () -> ConfiguracionLocal,
    private val parser: ParserPagoYape = ParserPagoYape(),
    private val encoladorProvider: () -> EncoladorPublicacion = { EncoladorPublicacion {} },
    private val relojMs: () -> Long = { System.currentTimeMillis() }
) : ProcesadorNotificacion {

    override fun procesar(sbn: StatusBarNotification): ResultadoProcesamiento {
        return try {
            val record = NotificationRecordExtractor.toLogRecord(sbn)
            NotificationLogFormatter.formatFullNotification(record, event = "POSTED")
                .forEach { line -> Log.i(LOG_TAG, line) }

            val notifKey = sbn.key
            if (notifKey.isNullOrBlank()) {
                Log.w(LOG_TAG, "OMITIDA_ROOM: notifKey nula o vacia")
                return ResultadoProcesamiento.FALLIDO
            }

            val deviceId = configuracionProvider().obtenerDeviceId()
            val clave = IdempotenciaPagos.calcularClave(
                deviceId = deviceId,
                notifKey = notifKey,
                postTime = record.postTimeMs
            )
            val parseado = parser.parsear(
                title = record.title,
                text = record.text,
                bigText = record.bigText
            )

            val pago = PagoEntity(
                clave = clave,
                notifKey = notifKey,
                postTime = record.postTimeMs,
                remitente = parseado.remitente,
                monto = parseado.monto,
                textoCrudo = parseado.textoCrudo,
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
                        "GUARDADO_ROOM clave=$clave remitente=${parseado.remitente ?: "<null>"} " +
                            "monto=${parseado.monto ?: "<null>"}"
                    )
                    runCatching {
                        encoladorProvider().encolar(clave)
                    }.onFailure { ex ->
                        Log.w(LOG_TAG, "Error en hook encoladorPublicacion para clave=$clave", ex)
                    }
                    ResultadoProcesamiento.CONFIRMADO
                }
                ResultadoGuardado.YA_EXISTIA -> {
                    Log.i(LOG_TAG, "DUPLICADO_ROOM clave=$clave; ya persistido")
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
