package com.dylanvillacorta.lectoryape.net

import com.dylanvillacorta.lectoryape.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Contrato del cliente HTTP de LectorYape hacia el servidor Go.
 */
interface ClienteServidor {
    suspend fun enviarPago(urlBase: String, tokenApp: String, pago: PagoNuevo): ResultadoEnvioPago
    suspend fun verificarSalud(urlBase: String): ResultadoSalud
    suspend fun enviarLatido(urlBase: String, tokenApp: String, latido: Latido): ResultadoLatido
}

/**
 * Implementacion manual del cliente HTTP usando un unico OkHttpClient compartido y kotlinx-serialization.
 * Nunca registra el token en Logcat ni en mensajes de error.
 */
class ClienteLectorYapeHttp(
    private val httpClient: OkHttpClient = okHttpCompartido,
    private val permitirHttp: Boolean = BuildConfig.DEBUG
) : ClienteServidor {

    override suspend fun enviarPago(
        urlBase: String,
        tokenApp: String,
        pago: PagoNuevo
    ): ResultadoEnvioPago = withContext(Dispatchers.IO) {
        val base = ValidacionUrlServidor.validarYNormalizar(urlBase, permitirHttp)
            ?: return@withContext ResultadoEnvioPago.ErrorPermanente(
                codigoHttp = 0,
                detail = "URL del servidor invalida o insegura."
            )
        val tokenLimpio = tokenApp.trim()
        if (tokenLimpio.isEmpty()) {
            return@withContext ResultadoEnvioPago.ErrorPermanente(
                codigoHttp = 0,
                detail = "Falta el token de la aplicacion."
            )
        }
        if (!esTokenHeaderValido(tokenLimpio)) {
            return@withContext ResultadoEnvioPago.ErrorPermanente(
                codigoHttp = 0,
                detail = "El token de la aplicacion tiene un formato invalido."
            )
        }

        val url = base.newBuilder()
            .addPathSegments("v1/pagos")
            .build()
        val payload = jsonCodec.encodeToString(PagoNuevo.serializer(), pago)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $tokenLimpio")
            .header("Accept", ACCEPT_HEADER)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val bodyTexto = response.body.string()
                when (response.code) {
                    200, 201 -> {
                        val resultado = runCatching {
                            jsonCodec.decodeFromString(ResultadoPago.serializer(), bodyTexto)
                        }.getOrNull()
                        if (resultado != null && resultado.seq >= 1L) {
                            ResultadoEnvioPago.Exito(
                                seq = resultado.seq,
                                duplicado = resultado.duplicado
                            )
                        } else {
                            ResultadoEnvioPago.ErrorTransitorio(
                                motivo = "Respuesta JSON invalida del servidor",
                                codigoHttp = response.code
                            )
                        }
                    }
                    429, in 500..599 -> {
                        val problema = parsearProblema(bodyTexto)
                        ResultadoEnvioPago.ErrorTransitorio(
                            motivo = mensajeError(problema, response.code),
                            codigoHttp = response.code
                        )
                    }
                    in 400..499 -> {
                        val problema = parsearProblema(bodyTexto)
                        ResultadoEnvioPago.ErrorPermanente(
                            codigoHttp = response.code,
                            detail = mensajeError(problema, response.code),
                            title = problema?.title?.takeIf { it.isNotBlank() }
                        )
                    }
                    else -> ResultadoEnvioPago.ErrorTransitorio(
                        motivo = "Codigo HTTP inesperado ${response.code}",
                        codigoHttp = response.code
                    )
                }
            }
        } catch (ex: IOException) {
            ResultadoEnvioPago.ErrorTransitorio(
                motivo = ex.javaClass.simpleName,
                codigoHttp = null
            )
        }
    }

    override suspend fun verificarSalud(urlBase: String): ResultadoSalud = withContext(Dispatchers.IO) {
        val base = ValidacionUrlServidor.validarYNormalizar(urlBase, permitirHttp)
            ?: return@withContext ResultadoSalud.ErrorPermanente(
                codigoHttp = 0,
                detail = "URL del servidor invalida o insegura."
            )

        val url = base.newBuilder()
            .addPathSegments("health")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", ACCEPT_HEADER)
            .get()
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val bodyTexto = response.body.string()
                when (response.code) {
                    200 -> {
                        val salud = runCatching {
                            jsonCodec.decodeFromString(Salud.serializer(), bodyTexto)
                        }.getOrNull()
                        if (salud?.status == "ok") {
                            ResultadoSalud.Ok
                        } else {
                            ResultadoSalud.ErrorTransitorio(
                                motivo = "Respuesta de salud inesperada",
                                codigoHttp = response.code
                            )
                        }
                    }
                    429, in 500..599 -> {
                        val problema = parsearProblema(bodyTexto)
                        ResultadoSalud.ErrorTransitorio(
                            motivo = mensajeError(problema, response.code),
                            codigoHttp = response.code
                        )
                    }
                    in 400..499 -> {
                        val problema = parsearProblema(bodyTexto)
                        ResultadoSalud.ErrorPermanente(
                            codigoHttp = response.code,
                            detail = mensajeError(problema, response.code)
                        )
                    }
                    else -> ResultadoSalud.ErrorTransitorio(
                        motivo = "Codigo HTTP inesperado ${response.code}",
                        codigoHttp = response.code
                    )
                }
            }
        } catch (ex: IOException) {
            ResultadoSalud.ErrorTransitorio(
                motivo = ex.javaClass.simpleName,
                codigoHttp = null
            )
        }
    }

    override suspend fun enviarLatido(
        urlBase: String,
        tokenApp: String,
        latido: Latido
    ): ResultadoLatido = withContext(Dispatchers.IO) {
        val base = ValidacionUrlServidor.validarYNormalizar(urlBase, permitirHttp)
            ?: return@withContext ResultadoLatido.ErrorPermanente(
                codigoHttp = 0,
                detail = "URL del servidor invalida o insegura."
            )
        val tokenLimpio = tokenApp.trim()
        if (tokenLimpio.isEmpty()) {
            return@withContext ResultadoLatido.ErrorPermanente(
                codigoHttp = 0,
                detail = "Falta el token de la aplicacion."
            )
        }
        if (!esTokenHeaderValido(tokenLimpio)) {
            return@withContext ResultadoLatido.ErrorPermanente(
                codigoHttp = 0,
                detail = "El token de la aplicacion tiene un formato invalido."
            )
        }

        val url = base.newBuilder()
            .addPathSegments("v1/latidos")
            .build()
        val payload = jsonCodec.encodeToString(Latido.serializer(), latido)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $tokenLimpio")
            .header("Accept", ACCEPT_HEADER)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val bodyTexto = response.body.string()
                when (response.code) {
                    200, 204 -> ResultadoLatido.Ok
                    429, in 500..599 -> {
                        val problema = parsearProblema(bodyTexto)
                        ResultadoLatido.ErrorTransitorio(
                            motivo = mensajeError(problema, response.code),
                            codigoHttp = response.code
                        )
                    }
                    in 400..499 -> {
                        val problema = parsearProblema(bodyTexto)
                        ResultadoLatido.ErrorPermanente(
                            codigoHttp = response.code,
                            detail = mensajeError(problema, response.code)
                        )
                    }
                    else -> ResultadoLatido.ErrorTransitorio(
                        motivo = "Codigo HTTP inesperado ${response.code}",
                        codigoHttp = response.code
                    )
                }
            }
        } catch (ex: IOException) {
            ResultadoLatido.ErrorTransitorio(
                motivo = ex.javaClass.simpleName,
                codigoHttp = null
            )
        }
    }

    private fun parsearProblema(bodyTexto: String): Problema? {
        if (bodyTexto.isBlank()) return null
        return runCatching {
            jsonCodec.decodeFromString(Problema.serializer(), bodyTexto)
        }.getOrNull()
    }

    private fun mensajeError(problema: Problema?, codigoHttp: Int): String {
        return problema?.detail?.takeIf { it.isNotBlank() }
            ?: problema?.title?.takeIf { it.isNotBlank() }
            ?: "Error HTTP $codigoHttp"
    }

    private fun esTokenHeaderValido(token: String): Boolean {
        return token.all { ch -> ch in '\u0021'..'\u007e' }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val ACCEPT_HEADER = "application/json, application/problem+json"

        val jsonCodec: Json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

        val okHttpCompartido: OkHttpClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        @Volatile
        private var instancia: ClienteLectorYapeHttp? = null

        fun instanciaCompartida(): ClienteLectorYapeHttp {
            return instancia ?: synchronized(this) {
                instancia ?: ClienteLectorYapeHttp().also { instancia = it }
            }
        }
    }
}
