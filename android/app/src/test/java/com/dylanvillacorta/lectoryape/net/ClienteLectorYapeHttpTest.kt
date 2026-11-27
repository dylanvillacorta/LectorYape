package com.dylanvillacorta.lectoryape.net

import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClienteLectorYapeHttpTest {

    private fun clienteConInterceptor(
        permitirHttp: Boolean = false,
        handler: (Request, String?) -> Pair<Int, String>
    ): ClienteLectorYapeHttp {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val bodyStr = req.body?.let { body ->
                    val buffer = Buffer()
                    body.writeTo(buffer)
                    buffer.readUtf8()
                }
                val (code, respBody) = handler(req, bodyStr)
                val mediaType = if (code >= 400) {
                    "application/problem+json; charset=utf-8"
                } else {
                    "application/json; charset=utf-8"
                }.toMediaType()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("HTTP $code")
                    .body(respBody.toResponseBody(mediaType))
                    .build()
            })
            .build()
        return ClienteLectorYapeHttp(httpClient = okHttp, permitirHttp = permitirHttp)
    }

    private fun pagoEjemplo(
        remitente: String? = "Juan Perez",
        monto: String? = "25.00"
    ): PagoNuevo {
        val postTime = 1732633500000L // 2024-11-26T10:05:00-05:00
        return PagoNuevo(
            clave = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            deviceId = "550e8400-e29b-41d4-a716-446655440000",
            notifKey = "0|com.bcp.innovacxion.yapeapp|1001|null|10234",
            postTime = postTime,
            pagadoEn = FormateadorFechaIso.aIso8601Lima(postTime),
            remitente = remitente,
            monto = monto,
            textoCrudo = "Yape! Juan Perez te envio un pago por S/ 25.00"
        )
    }

    @Test
    fun enviarPagoSerializaCuerpoYEncabezadosExactosYParsea201() = runTest {
        var capturedRequest: Request? = null
        var capturedBody: String? = null
        val cliente = clienteConInterceptor { req, body ->
            capturedRequest = req
            capturedBody = body
            201 to """{"seq":123,"duplicado":false,"extra_desconocido":"ignorar"}"""
        }

        val resultado = cliente.enviarPago(
            urlBase = "https://yape.ejemplo.com/",
            tokenApp = "mi-token-app",
            pago = pagoEjemplo()
        )

        assertEquals(ResultadoEnvioPago.Exito(seq = 123L, duplicado = false), resultado)
        val req = capturedRequest!!
        assertEquals("https://yape.ejemplo.com/v1/pagos", req.url.toString())
        assertEquals("Bearer mi-token-app", req.header("Authorization"))
        assertTrue(req.body!!.contentType().toString().startsWith("application/json"))

        val json = Json.parseToJsonElement(capturedBody!!).jsonObject
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            json["clave"]!!.jsonPrimitive.content
        )
        assertEquals("550e8400-e29b-41d4-a716-446655440000", json["device_id"]!!.jsonPrimitive.content)
        assertEquals("0|com.bcp.innovacxion.yapeapp|1001|null|10234", json["notif_key"]!!.jsonPrimitive.content)
        assertEquals("1732633500000", json["post_time"]!!.jsonPrimitive.content)
        assertEquals("2024-11-26T10:05:00-05:00", json["pagado_en"]!!.jsonPrimitive.content)
        assertEquals("Juan Perez", json["remitente"]!!.jsonPrimitive.content)
        assertEquals("25.00", json["monto"]!!.jsonPrimitive.content)
        assertEquals(
            "Yape! Juan Perez te envio un pago por S/ 25.00",
            json["texto_crudo"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun enviarPagoOmiteRemitenteYMontoCuandoSonNulos() = runTest {
        var capturedBody: String? = null
        val cliente = clienteConInterceptor { _, body ->
            capturedBody = body
            200 to """{"seq":123,"duplicado":true}"""
        }

        val resultado = cliente.enviarPago(
            urlBase = "https://yape.ejemplo.com",
            tokenApp = "tok",
            pago = pagoEjemplo(remitente = null, monto = null)
        )

        assertEquals(ResultadoEnvioPago.Exito(seq = 123L, duplicado = true), resultado)
        val json = Json.parseToJsonElement(capturedBody!!).jsonObject
        assertFalse(json.containsKey("remitente"))
        assertFalse(json.containsKey("monto"))
    }

    @Test
    fun parsea400ProblemJsonComoErrorPermanente() = runTest {
        val cliente = clienteConInterceptor { _, _ ->
            400 to """
                {
                  "type": "about:blank",
                  "title": "Solicitud invalida",
                  "status": 400,
                  "detail": "El campo monto debe tener formato decimal con 2 decimales."
                }
            """.trimIndent()
        }

        val resultado = cliente.enviarPago("https://yape.ejemplo.com", "tok", pagoEjemplo())

        assertEquals(
            ResultadoEnvioPago.ErrorPermanente(
                codigoHttp = 400,
                detail = "El campo monto debe tener formato decimal con 2 decimales.",
                title = "Solicitud invalida"
            ),
            resultado
        )
    }

    @Test
    fun parsea503YErrorRedComoErrorTransitorio() = runTest {
        val cliente503 = clienteConInterceptor { _, _ ->
            503 to """{"type":"about:blank","title":"Servicio no disponible","status":503,"detail":"Sin Postgres"}"""
        }
        val res503 = cliente503.enviarPago("https://yape.ejemplo.com", "tok", pagoEjemplo())
        assertEquals(ResultadoEnvioPago.ErrorTransitorio(motivo = "Sin Postgres", codigoHttp = 503), res503)

        val okHttpRed = OkHttpClient.Builder()
            .addInterceptor(Interceptor { throw IOException("fallo de red simulado") })
            .build()
        val clienteRed = ClienteLectorYapeHttp(httpClient = okHttpRed, permitirHttp = false)
        val resRed = clienteRed.enviarPago("https://yape.ejemplo.com", "tok", pagoEjemplo())
        assertEquals(ResultadoEnvioPago.ErrorTransitorio(motivo = "IOException", codigoHttp = null), resRed)
    }

    @Test
    fun validacionUrlRechazaHttpEnReleaseYAceptaEnDebug() = runTest {
        val clienteRelease = clienteConInterceptor(permitirHttp = false) { _, _ ->
            200 to """{"status":"ok"}"""
        }
        val clienteDebug = clienteConInterceptor(permitirHttp = true) { _, _ ->
            200 to """{"status":"ok"}"""
        }

        assertTrue(clienteRelease.verificarSalud("http://10.0.2.2:30620") is ResultadoSalud.ErrorPermanente)
        assertEquals(ResultadoSalud.Ok, clienteDebug.verificarSalud("http://10.0.2.2:30620"))
        assertEquals(ResultadoSalud.Ok, clienteRelease.verificarSalud("https://yape.ejemplo.com"))
    }

    @Test
    fun verificarSaludNoEnviaAuthorizationYParsea503() = runTest {
        var authHeader: String? = "no-null"
        val cliente = clienteConInterceptor { req, _ ->
            authHeader = req.header("Authorization")
            503 to """{"type":"about:blank","title":"Servicio no disponible","status":503,"detail":"Sin Postgres"}"""
        }

        val resultado = cliente.verificarSalud("https://yape.ejemplo.com")

        assertNull(authHeader)
        assertEquals(ResultadoSalud.ErrorTransitorio(motivo = "Sin Postgres", codigoHttp = 503), resultado)
    }

    @Test
    fun enviarLatidoEnviaCuerpoYParsea204() = runTest {
        var capturedBody: String? = null
        var capturedAuth: String? = null
        val cliente = clienteConInterceptor { req, body ->
            capturedAuth = req.header("Authorization")
            capturedBody = body
            204 to ""
        }

        val resultado = cliente.enviarLatido(
            urlBase = "https://yape.ejemplo.com",
            tokenApp = "token-latido",
            latido = Latido(
                deviceId = "550e8400-e29b-41d4-a716-446655440000",
                versionApp = "0.1.0",
                pendientes = 3,
                permisoNotificaciones = true
            )
        )

        assertEquals(ResultadoLatido.Ok, resultado)
        assertEquals("Bearer token-latido", capturedAuth)
        val json = Json.parseToJsonElement(capturedBody!!).jsonObject
        assertEquals("550e8400-e29b-41d4-a716-446655440000", json["device_id"]!!.jsonPrimitive.content)
        assertEquals("0.1.0", json["version_app"]!!.jsonPrimitive.content)
        assertEquals("3", json["pendientes"]!!.jsonPrimitive.content)
        assertEquals("true", json["permiso_notificaciones"]!!.jsonPrimitive.content)
    }
}
