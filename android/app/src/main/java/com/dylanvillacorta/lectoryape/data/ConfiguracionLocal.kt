package com.dylanvillacorta.lectoryape.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import java.util.UUID
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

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
 * Estado de la ultima prueba manual de conexion desde ConfigActivity.
 */
enum class EstadoPruebaConexion(val valor: String) {
    EN_PROGRESO("en_progreso"),
    EXITO("exito"),
    ERROR("error");

    companion object {
        fun desdeValor(valor: String?): EstadoPruebaConexion? {
            return entries.firstOrNull { it.valor == valor }
        }
    }
}

/**
 * Resultado persistido de la prueba de conexion (GET /health + POST /v1/latidos).
 */
data class ResultadoPruebaConexion(
    val estado: EstadoPruebaConexion,
    val detalle: String,
    val probadoEnMs: Long
)

/**
 * Estado del ultimo latido periodico enviado desde KeepaliveService.
 */
enum class EstadoUltimoLatido(val valor: String) {
    EXITO("exito"),
    ERROR("error");

    companion object {
        fun desdeValor(valor: String?): EstadoUltimoLatido? {
            return entries.firstOrNull { it.valor == valor }
        }
    }
}

/**
 * Resultado persistido del ultimo latido periodico (hora y exito/error).
 */
data class ResultadoUltimoLatido(
    val estado: EstadoUltimoLatido,
    val detalle: String,
    val ocurridoEnMs: Long
)

/**
 * Configuracion local persistida en SharedPreferences privadas del framework.
 * Genera device_id una sola vez en el primer arranque y nunca lo regenera.
 * El token_app se guarda cifrado con AES-GCM del Android Keystore.
 */
class ConfiguracionLocal internal constructor(
    private val prefs: SharedPreferences,
    private val cifrador: CifradorTokenKeystore = CifradorTokenKeystore()
) {

    constructor(context: Context) : this(
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        cifrador = CifradorTokenKeystore()
    )

    // commit() intencional para persistir de inmediato device_id y credenciales/migracion del token.
    @SuppressLint("ApplySharedPref")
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

    fun obtenerRetrasoCancelacionSegundos(): Int {
        if (!prefs.contains(KEY_RETRASO_CANCELACION_SEGUNDOS)) {
            return RETRASO_CANCELACION_DEFAULT_SEGUNDOS
        }
        val valor = try {
            prefs.getInt(KEY_RETRASO_CANCELACION_SEGUNDOS, RETRASO_CANCELACION_DEFAULT_SEGUNDOS)
        } catch (_: ClassCastException) {
            return RETRASO_CANCELACION_DEFAULT_SEGUNDOS
        }
        return if (valor in RETRASO_CANCELACION_MIN_SEGUNDOS..RETRASO_CANCELACION_MAX_SEGUNDOS) {
            valor
        } else {
            RETRASO_CANCELACION_DEFAULT_SEGUNDOS
        }
    }

    fun obtenerRetrasoCancelacionMs(): Long {
        return obtenerRetrasoCancelacionSegundos() * 1_000L
    }

    // commit() intencional para persistir de inmediato el estado para el listener en segundo plano.
    @SuppressLint("ApplySharedPref")
    fun guardarModoDiagnostico(activo: Boolean) {
        prefs.edit().putBoolean(KEY_MODO_DIAGNOSTICO, activo).commit()
    }

    fun obtenerModoDiagnostico(): Boolean = prefs.getBoolean(KEY_MODO_DIAGNOSTICO, false)

    // commit() intencional para persistir de inmediato el retraso ante force-stop o reinicio.
    @SuppressLint("ApplySharedPref")
    fun guardarRetrasoCancelacionSegundos(segundos: Int) {
        require(segundos in RETRASO_CANCELACION_MIN_SEGUNDOS..RETRASO_CANCELACION_MAX_SEGUNDOS) {
            "El retraso debe estar entre $RETRASO_CANCELACION_MIN_SEGUNDOS y $RETRASO_CANCELACION_MAX_SEGUNDOS segundos"
        }
        prefs.edit().putInt(KEY_RETRASO_CANCELACION_SEGUNDOS, segundos).commit()
    }

    @SuppressLint("ApplySharedPref")
    fun obtenerTokenApp(): String? {
        synchronized(tokenLock) {
            val cifrado = prefs.getString(KEY_TOKEN_APP_CIFRADO, null)
            if (cifrado != null) {
                val descifrado = cifrador.descifrar(cifrado)
                if (descifrado != null) {
                    if (prefs.contains(KEY_TOKEN_APP)) {
                        prefs.edit().remove(KEY_TOKEN_APP).commit()
                    }
                    return descifrado
                }
                // Si la clave de Keystore se perdio o el texto cifrado es invalido,
                // se trata como token ausente y se pide reingresarlo sin crashear.
                prefs.edit()
                    .remove(KEY_TOKEN_APP_CIFRADO)
                    .remove(KEY_TOKEN_APP)
                    .putBoolean(KEY_TOKEN_REQUIERE_REINGRESO, true)
                    .commit()
                return null
            }

            val legadoEnClaro = prefs.getString(KEY_TOKEN_APP, null)
            if (legadoEnClaro != null) {
                if (legadoEnClaro.isBlank()) {
                    prefs.edit().remove(KEY_TOKEN_APP).commit()
                    return null
                }
                val migrado = cifrador.cifrar(legadoEnClaro)
                if (migrado != null) {
                    prefs.edit()
                        .putString(KEY_TOKEN_APP_CIFRADO, migrado)
                        .remove(KEY_TOKEN_APP)
                        .putBoolean(KEY_TOKEN_REQUIERE_REINGRESO, false)
                        .commit()
                    return legadoEnClaro
                }
                prefs.edit().remove(KEY_TOKEN_APP).commit()
            }
            return null
        }
    }

    @SuppressLint("ApplySharedPref")
    fun guardarTokenApp(token: String) {
        synchronized(tokenLock) {
            if (token.isBlank()) {
                prefs.edit()
                    .remove(KEY_TOKEN_APP_CIFRADO)
                    .remove(KEY_TOKEN_APP)
                    .putBoolean(KEY_TOKEN_REQUIERE_REINGRESO, false)
                    .commit()
                return
            }
            val cifrado = cifrador.cifrar(token)
                ?: throw IllegalStateException("No se pudo cifrar el token con Android Keystore")
            prefs.edit()
                .putString(KEY_TOKEN_APP_CIFRADO, cifrado)
                .remove(KEY_TOKEN_APP)
                .putBoolean(KEY_TOKEN_REQUIERE_REINGRESO, false)
                .commit()
        }
    }

    fun tokenRequiereReingreso(): Boolean = prefs.getBoolean(KEY_TOKEN_REQUIERE_REINGRESO, false)

    fun guardarResultadoPruebaConexion(
        estado: EstadoPruebaConexion,
        detalle: String,
        probadoEnMs: Long
    ) {
        prefs.edit()
            .putString(KEY_TEST_ESTADO, estado.valor)
            .putString(KEY_TEST_DETALLE, detalle)
            .putLong(KEY_TEST_PROBADO_EN, probadoEnMs)
            .apply()
    }

    fun obtenerResultadoPruebaConexion(): ResultadoPruebaConexion? {
        val estado = EstadoPruebaConexion.desdeValor(prefs.getString(KEY_TEST_ESTADO, null))
            ?: return null
        val detalle = prefs.getString(KEY_TEST_DETALLE, null) ?: ""
        val probadoEn = prefs.getLong(KEY_TEST_PROBADO_EN, 0L)
        return ResultadoPruebaConexion(
            estado = estado,
            detalle = detalle,
            probadoEnMs = probadoEn
        )
    }

    fun observarResultadoPruebaConexion(): Flow<ResultadoPruebaConexion?> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null ||
                key == KEY_TEST_ESTADO ||
                key == KEY_TEST_DETALLE ||
                key == KEY_TEST_PROBADO_EN
            ) {
                trySend(obtenerResultadoPruebaConexion())
            }
        }
        trySend(obtenerResultadoPruebaConexion())
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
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

    fun observarUltimoErrorPublicacion(): Flow<UltimoErrorPublicacion?> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null ||
                key == KEY_ERR_CLAVE ||
                key == KEY_ERR_CODIGO ||
                key == KEY_ERR_DETALLE ||
                key == KEY_ERR_OCURRIDO_EN
            ) {
                trySend(obtenerUltimoErrorPublicacion())
            }
        }
        trySend(obtenerUltimoErrorPublicacion())
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun limpiarUltimoErrorPublicacion() {
        prefs.edit()
            .remove(KEY_ERR_CLAVE)
            .remove(KEY_ERR_CODIGO)
            .remove(KEY_ERR_DETALLE)
            .remove(KEY_ERR_OCURRIDO_EN)
            .apply()
    }

    fun guardarResultadoUltimoLatido(
        estado: EstadoUltimoLatido,
        detalle: String,
        ocurridoEnMs: Long
    ) {
        prefs.edit()
            .putString(KEY_LATIDO_ESTADO, estado.valor)
            .putString(KEY_LATIDO_DETALLE, detalle)
            .putLong(KEY_LATIDO_OCURRIDO_EN, ocurridoEnMs)
            .apply()
    }

    fun obtenerResultadoUltimoLatido(): ResultadoUltimoLatido? {
        val estado = EstadoUltimoLatido.desdeValor(prefs.getString(KEY_LATIDO_ESTADO, null))
            ?: return null
        val detalle = prefs.getString(KEY_LATIDO_DETALLE, null) ?: ""
        val ocurridoEn = prefs.getLong(KEY_LATIDO_OCURRIDO_EN, 0L)
        return ResultadoUltimoLatido(
            estado = estado,
            detalle = detalle,
            ocurridoEnMs = ocurridoEn
        )
    }

    fun observarResultadoUltimoLatido(): Flow<ResultadoUltimoLatido?> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null ||
                key == KEY_LATIDO_ESTADO ||
                key == KEY_LATIDO_DETALLE ||
                key == KEY_LATIDO_OCURRIDO_EN
            ) {
                trySend(obtenerResultadoUltimoLatido())
            }
        }
        trySend(obtenerResultadoUltimoLatido())
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    companion object {
        const val PREFS_NAME = "lectoryape_config"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_SERVER_URL = "server_url"
        const val KEY_TOKEN_APP = "token_app"
        const val KEY_TOKEN_APP_CIFRADO = "token_app_cifrado"
        const val KEY_TOKEN_REQUIERE_REINGRESO = "token_requiere_reingreso"
        const val KEY_TEST_ESTADO = "prueba_conexion_estado"
        const val KEY_TEST_DETALLE = "prueba_conexion_detalle"
        const val KEY_TEST_PROBADO_EN = "prueba_conexion_probado_en"
        const val KEY_ERR_CLAVE = "ultimo_error_pub_clave"
        const val KEY_ERR_CODIGO = "ultimo_error_pub_codigo"
        const val KEY_ERR_DETALLE = "ultimo_error_pub_detalle"
        const val KEY_ERR_OCURRIDO_EN = "ultimo_error_pub_ocurrido_en"
        const val KEY_LATIDO_ESTADO = "ultimo_latido_estado"
        const val KEY_LATIDO_DETALLE = "ultimo_latido_detalle"
        const val KEY_LATIDO_OCURRIDO_EN = "ultimo_latido_ocurrido_en"
        const val KEY_RETRASO_CANCELACION_SEGUNDOS = "retraso_cancelacion_segundos"
        const val KEY_MODO_DIAGNOSTICO = "modo_diagnostico"
        const val RETRASO_CANCELACION_DEFAULT_SEGUNDOS = 10
        const val RETRASO_CANCELACION_MIN_SEGUNDOS = 0
        const val RETRASO_CANCELACION_MAX_SEGUNDOS = 300
        const val RETRASO_CANCELACION_DEFAULT_MS = RETRASO_CANCELACION_DEFAULT_SEGUNDOS * 1_000L

        private val deviceIdLock = Any()
        private val tokenLock = Any()
    }
}
