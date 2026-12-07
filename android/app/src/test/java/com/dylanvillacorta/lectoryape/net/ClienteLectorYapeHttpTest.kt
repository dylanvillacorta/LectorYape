package com.dylanvillacorta.lectoryape.net

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
        monto: String? = "25.00",
        codigo: String? = "482",
        esquema: String = "YAPE_PAGO_CON_CODIGO_V1"
    ): PagoNuevo {
        val postTime = 1732633500000L // 2024-11-26T10:05:00-05:00
        return PagoNuevo(
            clave = "eb102de417b82e6857be3878cffbd71fa9cae314f63d0027b498835af9395c6a7a6626d0ea7eab65dddf92916684968c17eca74b72c783aef929d2080b5bd145",
            deviceId = "550e8400-e29b-41d4-a716-446655440000",
            notifKey = "0|com.bcp.innovacxion.yapeapp|1001|null|10234",
            postTime = postTime,
            pagadoEn = FormateadorFechaIso.aIso8601Lima(postTime),
            remitente = remitente,
            monto = monto,
            codigo = codigo,
            esquema = esquema,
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
            "eb102de417b82e6857be3878cffbd71fa9cae314f63d0027b498835af9395c6a7a6626d0ea7eab65dddf92916684968c17eca74b72c783aef929d2080b5bd145",
            json["clave"]!!.jsonPrimitive.content
        )
        assertEquals("550e8400-e29b-41d4-a716-446655440000", json["device_id"]!!.jsonPrimitive.content)
        assertEquals("0|com.bcp.innovacxion.yapeapp|1001|null|10234", json["notif_key"]!!.jsonPrimitive.content)
        assertEquals("1732633500000", json["post_time"]!!.jsonPrimitive.content)
        assertEquals("2024-11-26T10:05:00-05:00", json["pagado_en"]!!.jsonPrimitive.content)
        assertEquals("Juan Perez", json["remitente"]!!.jsonPrimitive.content)
        assertEquals("25.00", json["monto"]!!.jsonPrimitive.content)
        assertEquals("482", json["codigo"]!!.jsonPrimitive.content)
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", json["esquema"]!!.jsonPrimitive.content)
        assertEquals(
            "Yape! Juan Perez te envio un pago por S/ 25.00",
            json["texto_crudo"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun enviarPagoOmiteRemitenteMontoYCodigoCuandoSonNulos() = runTest {
        var capturedBody: String? = null
        val cliente = clienteConInterceptor { _, body ->
            capturedBody = body
            200 to """{"seq":123,"duplicado":true}"""
        }

        val resultado = cliente.enviarPago(
            urlBase = "https://yape.ejemplo.com",
            tokenApp = "tok",
            pago = pagoEjemplo(
                remitente = null,
                monto = null,
                codigo = null,
                esquema = "PAQUETE_SIN_ESQUEMA"
            )
        )

        assertEquals(ResultadoEnvioPago.Exito(seq = 123L, duplicado = true), resultado)
        val json = Json.parseToJsonElement(capturedBody!!).jsonObject
        assertFalse(json.containsKey("remitente"))
        assertFalse(json.containsKey("monto"))
        assertFalse(json.containsKey("codigo"))
        assertEquals("PAQUETE_SIN_ESQUEMA", json["esquema"]!!.jsonPrimitive.content)
    }

    @Test
    fun enviarPagoSerializaOtraBilleteraSinCodigoYConEsquemaExacto() = runTest {
        var capturedBody: String? = null
        val cliente = clienteConInterceptor { _, body ->
            capturedBody = body
            201 to """{"seq":45,"duplicado":false}"""
        }

        val resultado = cliente.enviarPago(
            urlBase = "https://yape.ejemplo.com",
            tokenApp = "tok",
            pago = pagoEjemplo(
                remitente = "MARTA SOFIA RIOS CALLE",
                monto = "19.50",
                codigo = null,
                esquema = "YAPE_PAGO_OTRA_BILLETERA_V1"
            )
        )

        assertEquals(ResultadoEnvioPago.Exito(seq = 45L, duplicado = false), resultado)
        val json = Json.parseToJsonElement(capturedBody!!).jsonObject
        assertFalse(json.containsKey("codigo"))
        assertFalse(capturedBody!!.contains("\"codigo\""))
        assertEquals("YAPE_PAGO_OTRA_BILLETERA_V1", json["esquema"]!!.jsonPrimitive.content)
        assertEquals(
            setOf("clave", "device_id", "notif_key", "post_time", "pagado_en", "remitente", "monto", "esquema", "texto_crudo"),
            json.keys
        )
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
    fun validacionUrlRechazaHttpEnReleaseYAceptaSoloEmuladorOLocalhostEnDebug() = runTest {
        var llamadasHttp = 0
        val clienteRelease = clienteConInterceptor(permitirHttp = false) { _, _ ->
            llamadasHttp++
            200 to """{"status":"ok"}"""
        }
        val clienteDebug = clienteConInterceptor(permitirHttp = true) { req, _ ->
            if (req.url.encodedPath == "/v1/latidos") {
                204 to ""
            } else {
                200 to """{"status":"ok"}"""
            }
        }

        val latido = Latido("550e8400-e29b-41d4-a716-446655440000", "0.1.0", 0, true)
        for (urlHttp in listOf("http://10.0.2.2:30620", "http://localhost:30620", "http://pagos.ejemplo.com")) {
            assertTrue(clienteRelease.verificarSalud(urlHttp) is ResultadoSalud.ErrorPermanente)
            assertTrue(clienteRelease.enviarPago(urlHttp, "tok", pagoEjemplo()) is ResultadoEnvioPago.ErrorPermanente)
            assertTrue(clienteRelease.enviarLatido(urlHttp, "tok", latido) is ResultadoLatido.ErrorPermanente)
        }
        assertEquals(0, llamadasHttp)

        assertEquals(ResultadoSalud.Ok, clienteDebug.verificarSalud("http://10.0.2.2:30620"))
        assertEquals(ResultadoSalud.Ok, clienteDebug.verificarSalud("http://localhost:30620"))
        assertEquals(ResultadoLatido.Ok, clienteDebug.enviarLatido("http://localhost:30620", "tok", latido))
        assertTrue(clienteDebug.verificarSalud("http://pagos.ejemplo.com") is ResultadoSalud.ErrorPermanente)
        assertTrue(clienteDebug.verificarSalud("http://127.0.0.1:30620") is ResultadoSalud.ErrorPermanente)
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
        assertEquals(
            setOf("device_id", "version_app", "pendientes", "permiso_notificaciones"),
            json.keys
        )
    }

    @Test
    fun pagoNuevoTieneClavesExactasDelContratoSinCamposExtra() = runTest {
        var capturedWithOptionals: String? = null
        var capturedWithoutOptionals: String? = null
        var call = 0
        val cliente = clienteConInterceptor { _, body ->
            call++
            if (call == 1) capturedWithOptionals = body else capturedWithoutOptionals = body
            201 to """{"seq":1,"duplicado":false}"""
        }

        cliente.enviarPago("https://yape.ejemplo.com", "tok", pagoEjemplo())
        cliente.enviarPago(
            "https://yape.ejemplo.com",
            "tok",
            pagoEjemplo(remitente = null, monto = null, codigo = null, esquema = "PAQUETE_SIN_ESQUEMA")
        )

        val jsonCon = Json.parseToJsonElement(capturedWithOptionals!!).jsonObject
        assertEquals(
            setOf("clave", "device_id", "notif_key", "post_time", "pagado_en", "remitente", "monto", "codigo", "esquema", "texto_crudo"),
            jsonCon.keys
        )
        val jsonSin = Json.parseToJsonElement(capturedWithoutOptionals!!).jsonObject
        assertEquals(
            setOf("clave", "device_id", "notif_key", "post_time", "pagado_en", "esquema", "texto_crudo"),
            jsonSin.keys
        )
    }

    @Test
    fun clasifica429Y4xxYErrorDeRedYTimeout() = runTest {
        val c429 = clienteConInterceptor { _, _ ->
            429 to """{"type":"about:blank","title":"Limitado","status":429,"detail":"Demasiadas peticiones"}"""
        }
        assertEquals(
            ResultadoEnvioPago.ErrorTransitorio(motivo = "Demasiadas peticiones", codigoHttp = 429),
            c429.enviarPago("https://yape.ejemplo.com", "tok", pagoEjemplo())
        )

        val c401 = clienteConInterceptor { _, _ -> 401 to "" }
        assertEquals(
            ResultadoEnvioPago.ErrorPermanente(codigoHttp = 401, detail = "Error HTTP 401", title = null),
            c401.enviarPago("https://yape.ejemplo.com", "tok", pagoEjemplo())
        )

        val c403 = clienteConInterceptor { _, _ -> 403 to "{json roto" }
        assertEquals(
            ResultadoEnvioPago.ErrorPermanente(codigoHttp = 403, detail = "Error HTTP 403", title = null),
            c403.enviarPago("https://yape.ejemplo.com", "tok", pagoEjemplo())
        )

        val c422 = clienteConInterceptor { _, _ -> 422 to """{"title":"No procesable","detail":"   "}""" }
        assertEquals(
            ResultadoEnvioPago.ErrorPermanente(codigoHttp = 422, detail = "No procesable", title = "No procesable"),
            c422.enviarPago("https://yape.ejemplo.com", "tok", pagoEjemplo())
        )

        val okHttpTimeout = OkHttpClient.Builder()
            .addInterceptor(Interceptor { throw SocketTimeoutException("timeout") })
            .build()
        val cTimeout = ClienteLectorYapeHttp(httpClient = okHttpTimeout, permitirHttp = false)
        assertEquals(
            ResultadoEnvioPago.ErrorTransitorio(motivo = "SocketTimeoutException", codigoHttp = null),
            cTimeout.enviarPago("https://yape.ejemplo.com", "tok", pagoEjemplo())
        )
    }

    @Test
    fun respuesta200O201MalFormadaOVaciaOConSeqInvalidoEsTransitoria() = runTest {
        val cuerposInvalidos = listOf("", "{mal", "{}", """{"seq":0,"duplicado":false}""", """{"seq":-5,"duplicado":true}""")
        for (cuerpo in cuerposInvalidos) {
            val cliente = clienteConInterceptor { _, _ -> 201 to cuerpo }
            val res = cliente.enviarPago("https://yape.ejemplo.com", "tok", pagoEjemplo())
            assertTrue("Debio ser transitorio para cuerpo=$cuerpo, fue=$res", res is ResultadoEnvioPago.ErrorTransitorio)
        }
    }

    @Test
    fun normalizacionUrlSinBarraDuplicadaYRechazoDeUrlInvalida() = runTest {
        val urlsCapturadas = mutableListOf<String>()
        val cliente = clienteConInterceptor(permitirHttp = true) { req, _ ->
            urlsCapturadas.add(req.url.toString())
            200 to """{"status":"ok"}"""
        }

        assertEquals(ResultadoSalud.Ok, cliente.verificarSalud("  https://yape.ejemplo.com///  "))
        assertEquals(ResultadoSalud.Ok, cliente.verificarSalud("http://10.0.2.2:30620/sub///"))
        assertEquals(
            listOf(
                "https://yape.ejemplo.com/health",
                "http://10.0.2.2:30620/sub/health"
            ),
            urlsCapturadas
        )

        assertNull(ValidacionUrlServidor.validarYNormalizar("ftp://yape.ejemplo.com", permitirHttp = true))
        assertNull(ValidacionUrlServidor.validarYNormalizar("https://yape.ejemplo.com?a=1", permitirHttp = true))
        assertNull(ValidacionUrlServidor.validarYNormalizar("https://yape.ejemplo.com#frag", permitirHttp = true))
        assertNull(ValidacionUrlServidor.validarYNormalizar("https://user:pass@yape.ejemplo.com", permitirHttp = true))
        assertNull(ValidacionUrlServidor.validarYNormalizar("   ", permitirHttp = true))
    }

    @Test
    fun tokenConCaracteresInvalidosNoLanzaNiFiltraToken() = runTest {
        val tokenSecreto = "secreto\ninvalido"
        val cliente = clienteConInterceptor { _, _ ->
            throw AssertionError("No debio ejecutarse HTTP")
        }

        val resPago = cliente.enviarPago("https://yape.ejemplo.com", tokenSecreto, pagoEjemplo())
        assertTrue(resPago is ResultadoEnvioPago.ErrorPermanente)
        assertFalse((resPago as ResultadoEnvioPago.ErrorPermanente).detail.contains("secreto"))

        val resLatido = cliente.enviarLatido(
            "https://yape.ejemplo.com",
            tokenSecreto,
            Latido("550e8400-e29b-41d4-a716-446655440000", "0.1.0", 0, true)
        )
        assertTrue(resLatido is ResultadoLatido.ErrorPermanente)
        assertFalse((resLatido as ResultadoLatido.ErrorPermanente).detail.contains("secreto"))
    }

    @Test
    fun cierraElBodyDeCadaRespuestaYReutilizaOkHttpUnico() = runTest {
        var cierres = 0
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val bodyDelegado = """{"seq":7,"duplicado":false}""".toResponseBody("application/json".toMediaType())
                val trackingBody = object : ResponseBody() {
                    override fun contentType(): MediaType? = bodyDelegado.contentType()
                    override fun contentLength(): Long = bodyDelegado.contentLength()
                    override fun source(): BufferedSource = bodyDelegado.source()
                    override fun close() {
                        cierres++
                        bodyDelegado.close()
                    }
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(201)
                    .message("Created")
                    .body(trackingBody)
                    .build()
            })
            .build()

        val cliente = ClienteLectorYapeHttp(httpClient = okHttp, permitirHttp = false)
        val res = cliente.enviarPago("https://yape.ejemplo.com", "tok", pagoEjemplo())
        assertEquals(ResultadoEnvioPago.Exito(seq = 7L, duplicado = false), res)
        assertEquals(1, cierres)
        assertSame(ClienteLectorYapeHttp.okHttpCompartido, ClienteLectorYapeHttp.okHttpCompartido)
    }

    @Test
    fun formateadorIsoUsaZonaAmericaLimaDesdePostTime() {
        // 2024-11-27T04:59:59.123Z -> 2024-11-26T23:59:59.123-05:00 en Lima
        val iso = FormateadorFechaIso.aIso8601Lima(1732683599123L)
        assertEquals("2024-11-26T23:59:59.123-05:00", iso)
    }
}
