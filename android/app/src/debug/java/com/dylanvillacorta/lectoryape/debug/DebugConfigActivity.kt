package com.dylanvillacorta.lectoryape.debug

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.keepalive.KeepaliveService
import com.dylanvillacorta.lectoryape.net.ValidacionUrlServidor
import com.dylanvillacorta.lectoryape.sync.EncoladorPublicador

/**
 * Actividad exclusiva de debug para configurar URL, token y arranque del servicio por adb
 * sin interactuar con la UI. Se cierra inmediatamente al finalizar `onCreate`.
 */
class DebugConfigActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val config = ConfiguracionLocal(this)
        val serverUrl = intent.getStringExtra(EXTRA_SERVER_URL)
        val tokenApp = intent.getStringExtra(EXTRA_TOKEN_APP)
        val startKeepalive = intent.getBooleanExtra(EXTRA_START_KEEPALIVE, true)
        val enqueueSync = intent.getBooleanExtra(EXTRA_ENQUEUE_SYNC, false)
        val probeConnection = intent.getBooleanExtra(EXTRA_PROBE_CONNECTION, false)

        if (!serverUrl.isNullOrBlank()) {
            val normalizada = ValidacionUrlServidor.validarYNormalizar(serverUrl, permitirHttp = true)
            if (normalizada != null) {
                config.guardarUrlServidor(normalizada.toString().trimEnd('/'))
            } else {
                Log.w(LOG_TAG, "URL invalida recibida en DebugConfigActivity: $serverUrl")
            }
        }

        if (!tokenApp.isNullOrBlank()) {
            config.guardarTokenApp(tokenApp.trim())
        }

        val deviceId = config.obtenerDeviceId()

        if (startKeepalive) {
            KeepaliveService.iniciar(this)
        }
        if (probeConnection) {
            val probeIntent = Intent(KeepaliveService.ACTION_PROBAR_CONEXION).apply {
                component = ComponentName(this@DebugConfigActivity, KeepaliveService::class.java)
            }
            startForegroundService(probeIntent)
        }
        if (enqueueSync) {
            EncoladorPublicador.encolar(this)
        }

        Log.i(
            LOG_TAG,
            "DebugConfigActivity aplicada (deviceId=$deviceId, urlConfigurada=${!config.obtenerUrlServidor().isNullOrBlank()}, tokenConfigurado=${!config.obtenerTokenApp().isNullOrBlank()}, startKeepalive=$startKeepalive)"
        )
        finish()
    }

    companion object {
        private const val LOG_TAG = "LectorYapeDebug"
        const val EXTRA_SERVER_URL = "server_url"
        const val EXTRA_TOKEN_APP = "token_app"
        const val EXTRA_START_KEEPALIVE = "start_keepalive"
        const val EXTRA_ENQUEUE_SYNC = "enqueue_sync"
        const val EXTRA_PROBE_CONNECTION = "probe_connection"
    }
}
