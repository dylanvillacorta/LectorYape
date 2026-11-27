package com.dylanvillacorta.lectoryape.keepalive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Receptor de `BOOT_COMPLETED` que arranca [KeepaliveService] tras el reinicio del dispositivo.
 *
 * Omite `LOCKED_BOOT_COMPLETED` porque la configuracion local y la base Room viven en
 * almacenamiento cifrado por credenciales (disponible solo tras el primer desbloqueo).
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        Log.i(LOG_TAG, "BOOT_COMPLETED recibido; iniciando KeepaliveService")
        KeepaliveService.iniciar(context)
    }

    companion object {
        private const val LOG_TAG = "LectorYapeBootReceiver"
    }
}
