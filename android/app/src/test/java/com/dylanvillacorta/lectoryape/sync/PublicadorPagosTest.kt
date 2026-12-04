package com.dylanvillacorta.lectoryape.sync

import com.dylanvillacorta.lectoryape.net.ClienteServidor
import com.dylanvillacorta.lectoryape.net.Latido
import com.dylanvillacorta.lectoryape.net.PagoNuevo
import com.dylanvillacorta.lectoryape.net.ResultadoEnvioPago
import com.dylanvillacorta.lectoryape.net.ResultadoLatido
import com.dylanvillacorta.lectoryape.net.ResultadoSalud
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicadorPagosTest {

    private class FakeRepositorio(
        pendientesIniciales: List<PagoPendiente>
    ) : RepositorioPagosPublicador {
        private val pendientes = pendientesIniciales.toMutableList()
        val publicados = linkedMapOf<String, Pair<Long, Long>>()
        val errores = mutableListOf<Triple<String, Int, String>>()
        val erroresLimpiados = mutableListOf<String>()

        override suspend fun obtenerPendientesOrdenados(): List<PagoPendiente> =
            pendientes.sortedBy { it.postTime }

        override suspend fun marcarPublicado(clave: String, seqServidor: Long, publicadoEnMs: Long) {
            publicados[clave] = seqServidor to publicadoEnMs
            pendientes.removeAll { it.clave == clave }
        }

        override suspend fun registrarErrorPermanente(
            clave: String,
            codigoHttp: Int,
            detalle: String,
            ocurridoEnMs: Long
        ) {
            errores.add(Triple(clave, codigoHttp, detalle))
        }

        override suspend fun limpiarErrorSiCorresponde(clave: String) {
            erroresLimpiados.add(clave)
        }
    }

    private class FakeConfig(
        private val url: String? = "https://yape.ejemplo.com",
        private val token: String? = "token-secreto-123",
        private val deviceId: String = "550e8400-e29b-41d4-a716-446655440000"
    ) : ConfiguracionPublicador {
        override fun obtenerUrlServidor(): String? = url
        override fun obtenerTokenApp(): String? = token
        override fun obtenerDeviceId(): String = deviceId
    }

    private class FakeCliente(
        private val handler: (PagoNuevo) -> ResultadoEnvioPago
    ) : ClienteServidor {
        val enviados = mutableListOf<PagoNuevo>()

        override suspend fun enviarPago(
            urlBase: String,
            tokenApp: String,
            pago: PagoNuevo
        ): ResultadoEnvioPago {
            enviados.add(pago)
            return handler(pago)
        }

        override suspend fun verificarSalud(urlBase: String): ResultadoSalud =
            throw UnsupportedOperationException()

        override suspend fun enviarLatido(
            urlBase: String,
            tokenApp: String,
            latido: Latido
        ): ResultadoLatido = throw UnsupportedOperationException()
    }

    private fun pago(clave: String, postTime: Long) = PagoPendiente(
        clave = clave,
        notifKey = "0|yape|$clave",
        postTime = postTime,
        remitente = "Juan Perez",
        monto = "25.00",
        textoCrudo = "Yape! Juan Perez te envio S/ 25.00"
    )

    @Test
    fun todosPublicadosCon201MarcaSeqYFecha() = runTest {
        val repo = FakeRepositorio(listOf(pago("c1", 1000L), pago("c2", 2000L)))
        val cliente = FakeCliente { p ->
            val seq = if (p.clave == "c1") 10L else 11L
            ResultadoEnvioPago.Exito(seq = seq, duplicado = false)
        }
        val publicador = PublicadorPagos(repo, FakeConfig(), cliente) { 9999L }

        val resultado = publicador.publicarPendientes()

        assertEquals(ResultadoCicloPublicacion.Completado(publicados = 2, erroresPermanentes = 0), resultado)
        assertEquals(10L to 9999L, repo.publicados["c1"])
        assertEquals(11L to 9999L, repo.publicados["c2"])
        assertEquals(listOf("c1", "c2"), repo.erroresLimpiados)
    }

    @Test
    fun duplicado200TambienMarcaPublicado() = runTest {
        val repo = FakeRepositorio(listOf(pago("c1", 1000L)))
        val cliente = FakeCliente { ResultadoEnvioPago.Exito(seq = 42L, duplicado = true) }
        val publicador = PublicadorPagos(repo, FakeConfig(), cliente) { 5000L }

        val resultado = publicador.publicarPendientes()

        assertEquals(ResultadoCicloPublicacion.Completado(publicados = 1, erroresPermanentes = 0), resultado)
        assertEquals(42L to 5000L, repo.publicados["c1"])
    }

    @Test
    fun error500ReintentaSinMarcarYDetieneCiclo() = runTest {
        val repo = FakeRepositorio(listOf(pago("c1", 1000L), pago("c2", 2000L)))
        val cliente = FakeCliente {
            ResultadoEnvioPago.ErrorTransitorio(motivo = "Error interno", codigoHttp = 500)
        }
        val publicador = PublicadorPagos(repo, FakeConfig(), cliente) { 5000L }

        val resultado = publicador.publicarPendientes()

        assertTrue(resultado is ResultadoCicloPublicacion.Reintentar)
        assertTrue(repo.publicados.isEmpty())
        assertEquals(listOf("c1"), cliente.enviados.map { it.clave })
    }

    @Test
    fun errorRedReintentaSinMarcar() = runTest {
        val repo = FakeRepositorio(listOf(pago("c1", 1000L)))
        val cliente = FakeCliente {
            ResultadoEnvioPago.ErrorTransitorio(motivo = "SocketTimeoutException", codigoHttp = null)
        }
        val publicador = PublicadorPagos(repo, FakeConfig(), cliente) { 5000L }

        val resultado = publicador.publicarPendientes()

        assertEquals(ResultadoCicloPublicacion.Reintentar("SocketTimeoutException"), resultado)
        assertTrue(repo.publicados.isEmpty())
    }

    @Test
    fun error400DejaPendienteYSigueConElSiguiente() = runTest {
        val repo = FakeRepositorio(listOf(pago("c1", 1000L), pago("c2", 2000L)))
        val cliente = FakeCliente { p ->
            if (p.clave == "c1") {
                ResultadoEnvioPago.ErrorPermanente(codigoHttp = 400, detail = "monto invalido")
            } else {
                ResultadoEnvioPago.Exito(seq = 15L, duplicado = false)
            }
        }
        val publicador = PublicadorPagos(repo, FakeConfig(), cliente) { 7000L }

        val resultado = publicador.publicarPendientes()

        assertEquals(ResultadoCicloPublicacion.Completado(publicados = 1, erroresPermanentes = 1), resultado)
        assertEquals(null, repo.publicados["c1"])
        assertEquals(15L to 7000L, repo.publicados["c2"])
        assertEquals(listOf(Triple("c1", 400, "monto invalido")), repo.errores)
    }

    @Test
    fun error401DejaPendienteYRegistraError() = runTest {
        val repo = FakeRepositorio(listOf(pago("c1", 1000L)))
        val cliente = FakeCliente {
            ResultadoEnvioPago.ErrorPermanente(codigoHttp = 401, detail = "Token invalido")
        }
        val publicador = PublicadorPagos(repo, FakeConfig(), cliente) { 7000L }

        val resultado = publicador.publicarPendientes()

        assertEquals(ResultadoCicloPublicacion.Completado(publicados = 0, erroresPermanentes = 1), resultado)
        assertTrue(repo.publicados.isEmpty())
        assertEquals(listOf(Triple("c1", 401, "Token invalido")), repo.errores)
    }

    @Test
    fun enviaEnOrdenDePostTime() = runTest {
        val repo = FakeRepositorio(listOf(pago("c3", 3000L), pago("c1", 1000L), pago("c2", 2000L)))
        val cliente = FakeCliente { p ->
            ResultadoEnvioPago.Exito(seq = p.postTime, duplicado = false)
        }
        val publicador = PublicadorPagos(repo, FakeConfig(), cliente) { 8000L }

        val resultado = publicador.publicarPendientes()

        assertEquals(ResultadoCicloPublicacion.Completado(publicados = 3, erroresPermanentes = 0), resultado)
        assertEquals(listOf("c1", "c2", "c3"), cliente.enviados.map { it.clave })
    }

    @Test
    fun sinUrlOTokenNoEnviaNada() = runTest {
        val repo = FakeRepositorio(listOf(pago("c1", 1000L)))
        val cliente = FakeCliente { throw AssertionError("No debio llamarse") }

        val sinUrl = PublicadorPagos(repo, FakeConfig(url = null), cliente)
        val sinToken = PublicadorPagos(repo, FakeConfig(token = "  "), cliente)

        assertEquals(ResultadoCicloPublicacion.SinConfiguracion, sinUrl.publicarPendientes())
        assertEquals(ResultadoCicloPublicacion.SinConfiguracion, sinToken.publicarPendientes())
        assertTrue(cliente.enviados.isEmpty())
    }

    @Test
    fun error403Y429SeClasificanCorrectamente() = runTest {
        val repo403 = FakeRepositorio(listOf(pago("c1", 1000L), pago("c2", 2000L)))
        val cliente403 = FakeCliente { p ->
            if (p.clave == "c1") {
                ResultadoEnvioPago.ErrorPermanente(codigoHttp = 403, detail = "Sin permisos")
            } else {
                ResultadoEnvioPago.Exito(seq = 20L, duplicado = false)
            }
        }
        val res403 = PublicadorPagos(repo403, FakeConfig(), cliente403) { 9000L }.publicarPendientes()
        assertEquals(ResultadoCicloPublicacion.Completado(publicados = 1, erroresPermanentes = 1), res403)
        assertNull(repo403.publicados["c1"])
        assertEquals(20L to 9000L, repo403.publicados["c2"])

        val repo429 = FakeRepositorio(listOf(pago("c1", 1000L), pago("c2", 2000L)))
        val cliente429 = FakeCliente {
            ResultadoEnvioPago.ErrorTransitorio(motivo = "Too Many Requests", codigoHttp = 429)
        }
        val res429 = PublicadorPagos(repo429, FakeConfig(), cliente429) { 9000L }.publicarPendientes()
        assertEquals(ResultadoCicloPublicacion.Reintentar("Too Many Requests"), res429)
        assertTrue(repo429.publicados.isEmpty())
        assertEquals(listOf("c1"), cliente429.enviados.map { it.clave })
    }

    @Test
    fun reintentoConservaMismaClaveYEnviaPagadoEnIsoLimaYOmiteCamposBlancos() = runTest {
        val repo = FakeRepositorio(
            listOf(
                PagoPendiente(
                    clave = "a".repeat(128),
                    notifKey = "0|yape|1",
                    postTime = 1732633500000L,
                    remitente = "   ",
                    monto = "",
                    codigo = "  ",
                    esquema = "PAQUETE_SIN_ESQUEMA",
                    textoCrudo = "Yape! Pago recibido"
                )
            )
        )
        var intento = 0
        val cliente = FakeCliente {
            intento++
            if (intento == 1) {
                ResultadoEnvioPago.ErrorTransitorio(motivo = "Timeout", codigoHttp = null)
            } else {
                ResultadoEnvioPago.Exito(seq = 99L, duplicado = false)
            }
        }
        val publicador = PublicadorPagos(repo, FakeConfig(), cliente) { 12000L }

        val primerCiclo = publicador.publicarPendientes()
        val segundoCiclo = publicador.publicarPendientes()

        assertEquals(ResultadoCicloPublicacion.Reintentar("Timeout"), primerCiclo)
        assertEquals(ResultadoCicloPublicacion.Completado(publicados = 1, erroresPermanentes = 0), segundoCiclo)
        assertEquals(2, cliente.enviados.size)
        assertEquals(cliente.enviados[0].clave, cliente.enviados[1].clave)
        assertEquals("2024-11-26T10:05:00-05:00", cliente.enviados[0].pagadoEn)
        assertNull(cliente.enviados[0].remitente)
        assertNull(cliente.enviados[0].monto)
        assertNull(cliente.enviados[0].codigo)
        assertEquals("PAQUETE_SIN_ESQUEMA", cliente.enviados[0].esquema)
    }

    @Test
    fun pagoPendienteSha256PrevioAMigracionConservaClaveYQuedaPendienteAnte400SinBloquearNuevos() = runTest {
        val claveSha256Legada = "b".repeat(64)
        val claveSha512Nueva = "c".repeat(128)
        val repo = FakeRepositorio(
            listOf(
                PagoPendiente(
                    clave = claveSha256Legada,
                    notifKey = "0|com.bcp.innovacxion.yapeapp|10|null|1000",
                    postTime = 1732633500000L,
                    remitente = "Ana",
                    monto = "15.00",
                    codigo = null,
                    esquema = "PAQUETE_SIN_ESQUEMA",
                    textoCrudo = "Ana te envio S/ 15.00"
                ),
                PagoPendiente(
                    clave = claveSha512Nueva,
                    notifKey = "0|com.bcp.innovacxion.yapeapp|11|null|2000",
                    postTime = 1732633600000L,
                    remitente = "Marta Rio*",
                    monto = "20.00",
                    codigo = "264",
                    esquema = "YAPE_PAGO_CON_CODIGO_V1",
                    textoCrudo = "Marta Rio* te envió un pago por S/ 20.00. El cód. de seguridad es: 264"
                )
            )
        )
        val cliente = FakeCliente { p ->
            if (p.clave.length != 128) {
                ResultadoEnvioPago.ErrorPermanente(
                    codigoHttp = 400,
                    detail = "clave debe tener 128 hex SHA-512"
                )
            } else {
                ResultadoEnvioPago.Exito(seq = 101L, duplicado = false)
            }
        }
        val publicador = PublicadorPagos(repo, FakeConfig(), cliente) { 20000L }

        val resultado = publicador.publicarPendientes()

        assertEquals(ResultadoCicloPublicacion.Completado(publicados = 1, erroresPermanentes = 1), resultado)
        assertEquals(listOf(claveSha256Legada, claveSha512Nueva), cliente.enviados.map { it.clave })
        assertEquals(null, repo.publicados[claveSha256Legada])
        assertEquals(101L to 20000L, repo.publicados[claveSha512Nueva])
        assertEquals(
            listOf(Triple(claveSha256Legada, 400, "clave debe tener 128 hex SHA-512")),
            repo.errores
        )
        assertEquals(listOf(claveSha256Legada), repo.obtenerPendientesOrdenados().map { it.clave })
    }

    @Test
    fun releaseRechazaUrlHttpGuardadaPreviamenteYDejaPagoPendienteSinEnviarTrafico() = runTest {
        val repo = FakeRepositorio(listOf(pago("d".repeat(128), 1000L)))
        var llamadasRed = 0
        val okHttp = okhttp3.OkHttpClient.Builder()
            .addInterceptor {
                llamadasRed++
                throw AssertionError("No debio salir trafico HTTP en release")
            }
            .build()
        val clienteRelease = com.dylanvillacorta.lectoryape.net.ClienteLectorYapeHttp(
            httpClient = okHttp,
            permitirHttp = false
        )
        val configConHttpGuardada = FakeConfig(url = "http://10.0.2.2:30620")
        val publicador = PublicadorPagos(repo, configConHttpGuardada, clienteRelease) { 30000L }

        val resultado = publicador.publicarPendientes()

        assertEquals(ResultadoCicloPublicacion.Completado(publicados = 0, erroresPermanentes = 1), resultado)
        assertEquals(0, llamadasRed)
        assertTrue(repo.publicados.isEmpty())
        assertEquals(1, repo.obtenerPendientesOrdenados().size)
        assertEquals(0, repo.errores.single().second)
    }
}
