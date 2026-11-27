package com.dylanvillacorta.lectoryape.sync

import com.dylanvillacorta.lectoryape.net.ClienteServidor
import com.dylanvillacorta.lectoryape.net.Latido
import com.dylanvillacorta.lectoryape.net.PagoNuevo
import com.dylanvillacorta.lectoryape.net.ResultadoEnvioPago
import com.dylanvillacorta.lectoryape.net.ResultadoLatido
import com.dylanvillacorta.lectoryape.net.ResultadoSalud
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
}
