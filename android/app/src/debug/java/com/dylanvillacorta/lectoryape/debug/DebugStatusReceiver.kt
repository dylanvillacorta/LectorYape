package com.dylanvillacorta.lectoryape.debug

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import com.dylanvillacorta.lectoryape.keepalive.KeepaliveService
import com.dylanvillacorta.lectoryape.listener.YapeNotificationListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Receptor exclusivo de debug que consulta el estado real de Room y de los servicios
 * por `adb shell am broadcast` y devuelve un JSON en `resultData`.
 */
class DebugStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent?.action != ACTION_ESTADO_PAGOS) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = LectorYapeDatabase.getInstance(appContext).pagoDao()
                val config = ConfiguracionLocal(appContext)
                val pendientes = dao.contarPorEstado(EstadoPago.PENDIENTE)
                val publicados = dao.contarPorEstado(EstadoPago.PUBLICADO)

                val payload = JSONObject().apply {
                    put("pendientes", pendientes)
                    put("publicados", publicados)
                    put("total", pendientes + publicados)
                    put("device_id", config.obtenerDeviceId())
                    put("keepalive_corriendo", KeepaliveService.estaCorriendo())
                    put("listener_conectado", YapeNotificationListenerService.estaConectado())
                    put("permiso_notificaciones", KeepaliveService.tieneAccesoANotificaciones(appContext))
                }

                pendingResult.resultCode = Activity.RESULT_OK
                pendingResult.resultData = payload.toString()
            } catch (ex: Exception) {
                val errorPayload = JSONObject().apply {
                    put("error", ex.message ?: ex.javaClass.simpleName)
                }
                pendingResult.resultCode = Activity.RESULT_CANCELED
                pendingResult.resultData = errorPayload.toString()
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_ESTADO_PAGOS = "com.dylanvillacorta.lectoryape.debug.ESTADO_PAGOS"
    }
}
