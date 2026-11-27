package com.dylanvillacorta.lectoryape.data

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

/**
 * Configuracion local persistida en SharedPreferences privadas del framework.
 * Genera device_id una sola vez en el primer arranque y nunca lo regenera.
 * El cifrado de token_app con Android Keystore se implementara en B13.
 */
class ConfiguracionLocal(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun obtenerDeviceId(): String {
        val existente = prefs.getString(KEY_DEVICE_ID, null)
        if (!existente.isNullOrBlank()) {
            return existente
        }
        return synchronized(deviceIdLock) {
            val recheck = prefs.getString(KEY_DEVICE_ID, null)
            if (!recheck.isNullOrBlank()) {
                recheck
            } else {
                val nuevo = UUID.randomUUID().toString()
                prefs.edit().putString(KEY_DEVICE_ID, nuevo).commit()
                nuevo
            }
        }
    }

    fun obtenerUrlServidor(): String? = prefs.getString(KEY_SERVER_URL, null)

    fun guardarUrlServidor(url: String) {
        prefs.edit().putString(KEY_SERVER_URL, url).apply()
    }

    fun obtenerTokenApp(): String? = prefs.getString(KEY_TOKEN_APP, null)

    fun guardarTokenApp(token: String) {
        // B13 implementara el cifrado de este token con AES-GCM de Android Keystore.
        prefs.edit().putString(KEY_TOKEN_APP, token).apply()
    }

    companion object {
        const val PREFS_NAME = "lectoryape_config"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_SERVER_URL = "server_url"
        const val KEY_TOKEN_APP = "token_app"

        private val deviceIdLock = Any()
    }
}
