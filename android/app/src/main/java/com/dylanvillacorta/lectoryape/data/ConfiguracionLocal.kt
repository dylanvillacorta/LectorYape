package com.dylanvillacorta.lectoryape.data

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

/**
 * Ultimo error HTTP permanente (4xx) registrado al intentar publicar un pago.
 * Se persiste en ConfiguracionLocal para mostrarlo en el visor sin alterar el esquema Room.
 */
data class UltimoErrorPublicacion(
    val clavePago: String,
    val codigoHttp: Int,
    val detalle: String,
    val ocurridoEnMs: Long
)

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

    fun guardarUltimoErrorPublicacion(
        clavePago: String,
        codigoHttp: Int,
        detalle: String,
        ocurridoEnMs: Long
    ) {
        prefs.edit()
            .putString(KEY_ERR_CLAVE, clavePago)
            .putInt(KEY_ERR_CODIGO, codigoHttp)
            .putString(KEY_ERR_DETALLE, detalle)
            .putLong(KEY_ERR_OCURRIDO_EN, ocurridoEnMs)
            .apply()
    }

    fun obtenerUltimoErrorPublicacion(): UltimoErrorPublicacion? {
        val clave = prefs.getString(KEY_ERR_CLAVE, null) ?: return null
        val detalle = prefs.getString(KEY_ERR_DETALLE, null) ?: return null
        val codigo = prefs.getInt(KEY_ERR_CODIGO, 0)
        val ocurridoEn = prefs.getLong(KEY_ERR_OCURRIDO_EN, 0L)
        return UltimoErrorPublicacion(
            clavePago = clave,
            codigoHttp = codigo,
            detalle = detalle,
            ocurridoEnMs = ocurridoEn
        )
    }

    fun limpiarUltimoErrorPublicacion() {
        prefs.edit()
            .remove(KEY_ERR_CLAVE)
            .remove(KEY_ERR_CODIGO)
            .remove(KEY_ERR_DETALLE)
            .remove(KEY_ERR_OCURRIDO_EN)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "lectoryape_config"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_SERVER_URL = "server_url"
        const val KEY_TOKEN_APP = "token_app"
        const val KEY_ERR_CLAVE = "ultimo_error_pub_clave"
        const val KEY_ERR_CODIGO = "ultimo_error_pub_codigo"
        const val KEY_ERR_DETALLE = "ultimo_error_pub_detalle"
        const val KEY_ERR_OCURRIDO_EN = "ultimo_error_pub_ocurrido_en"

        private val deviceIdLock = Any()
    }
}
