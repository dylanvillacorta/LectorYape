package com.dylanvillacorta.lectoryape.sync

import com.dylanvillacorta.lectoryape.data.EstadoPruebaConexion
import com.dylanvillacorta.lectoryape.data.ResultadoPruebaConexion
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

class ProbadorConexionTest {

    @Test
    fun registraErrorSiFaltaUrlOToken() = runTest {
        val config = FakeConfiguracion(url = null, token = "tok")
        val probador = ProbadorConexion(
            configuracion = config,
            cliente = FakeCliente(),
            contadorPendientes = { 0 },
            reloj = { 1000L }
        )

        val resultado = probador.probar(permisoNotificaciones = true, versionApp = "0.1.0")
        assertEquals(EstadoPruebaConexion.ERROR, resultado.estado)
        assertEquals(EstadoPruebaConexion.ERROR, config.ultimoResultado?.estado)
    }

    @Test
    fun registraExitoCuandoSaludYLatidoRespondenOk() = runTest {
        val config = FakeConfiguracion(url = "https://pagos.ejemplo.com", token = "secreto")
        val cliente = FakeCliente(
            salud = ResultadoSalud.Ok,
            latido = ResultadoLatido.Ok
        )
        val probador = ProbadorConexion(
            configuracion = config,
            cliente = cliente,
            contadorPendientes = { 3 },
            reloj = { 2000L }
        )

        val resultado = probador.probar(permisoNotificaciones = true, versionApp = "0.1.0")
        assertEquals(EstadoPruebaConexion.EXITO, resultado.estado)
        assertEquals(3, cliente.ultimoLatidoEnviado?.pendientes)
        assertEquals(true, cliente.ultimoLatidoEnviado?.permisoNotificaciones)
        assertEquals(2000L, config.ultimoResultado?.probadoEnMs)
    }

    @Test
    fun registraErrorSiSaludFallaYSinEnviarLatido() = runTest {
        val config = FakeConfiguracion(url = "https://pagos.ejemplo.com", token = "secreto")
        val cliente = FakeCliente(
            salud = ResultadoSalud.ErrorTransitorio("SocketTimeoutException", null),
            latido = ResultadoLatido.Ok
        )
        val probador = ProbadorConexion(
            configuracion = config,
            cliente = cliente,
            contadorPendientes = { 0 },
            reloj = { 3000L }
        )

        val resultado = probador.probar(permisoNotificaciones = false, versionApp = "0.1.0")
        assertEquals(EstadoPruebaConexion.ERROR, resultado.estado)
        assertTrue(resultado.detalle.contains("GET /health"))
        assertEquals(null, cliente.ultimoLatidoEnviado)
    }

    @Test
    fun registraErrorSiLatidoEsRechazadoCon401() = runTest {
        val config = FakeConfiguracion(url = "https://pagos.ejemplo.com", token = "malo")
        val cliente = FakeCliente(
            salud = ResultadoSalud.Ok,
            latido = ResultadoLatido.ErrorPermanente(401, "Token invalido")
        )
        val probador = ProbadorConexion(
            configuracion = config,
            cliente = cliente,
            contadorPendientes = { 1 },
            reloj = { 4000L }
        )

        val resultado = probador.probar(permisoNotificaciones = true, versionApp = "0.1.0")
        assertEquals(EstadoPruebaConexion.ERROR, resultado.estado)
        assertTrue(resultado.detalle.contains("401"))
    }

    @Test
    fun registraErrorSiFaltaTokenConUrlValida() = runTest {
        val config = FakeConfiguracion(url = "https://pagos.ejemplo.com", token = "   ")
        val probador = ProbadorConexion(
            configuracion = config,
            cliente = FakeCliente(),
            contadorPendientes = { 0 },
            reloj = { 5000L }
        )

        val resultado = probador.probar(permisoNotificaciones = true, versionApp = "0.1.0")
        assertEquals(EstadoPruebaConexion.ERROR, resultado.estado)
        assertEquals(5000L, resultado.probadoEnMs)
        assertTrue(resultado.detalle.contains("URL", ignoreCase = true))
        assertTrue(resultado.detalle.contains("token", ignoreCase = true))
    }

    @Test
    fun registraErrorConHoraSiOcurreExcepcionInesperadaSinPropagar() = runTest {
        val config = FakeConfiguracion(url = "https://pagos.ejemplo.com", token = "secreto")
        val probador = ProbadorConexion(
            configuracion = config,
            cliente = FakeCliente(salud = ResultadoSalud.Ok, latido = ResultadoLatido.Ok),
            contadorPendientes = { error("fallo simulado en DAO") },
            reloj = { 6000L }
        )

        val resultado = probador.probar(permisoNotificaciones = true, versionApp = "0.1.0")
        assertEquals(EstadoPruebaConexion.ERROR, resultado.estado)
        assertEquals(6000L, resultado.probadoEnMs)
        assertEquals(EstadoPruebaConexion.ERROR, config.ultimoResultado?.estado)
        assertTrue(resultado.detalle.contains("IllegalStateException"))
    }

    private class FakeConfiguracion(
        private val url: String?,
        private val token: String?
    ) : ConfiguracionPruebaConexion {
        var ultimoResultado: ResultadoPruebaConexion? = null

        override fun obtenerUrlServidor(): String? = url
        override fun obtenerTokenApp(): String? = token
        override fun obtenerDeviceId(): String = "dev-123"
        override fun guardarResultadoPruebaConexion(
            estado: EstadoPruebaConexion,
            detalle: String,
            probadoEnMs: Long
        ) {
            ultimoResultado = ResultadoPruebaConexion(estado, detalle, probadoEnMs)
        }
    }

    private class FakeCliente(
        private val salud: ResultadoSalud = ResultadoSalud.Ok,
        private val latido: ResultadoLatido = ResultadoLatido.Ok
    ) : ClienteServidor {
        var ultimoLatidoEnviado: Latido? = null

        override suspend fun enviarPago(
            urlBase: String,
            tokenApp: String,
            pago: PagoNuevo
        ): ResultadoEnvioPago = ResultadoEnvioPago.Exito(1L, false)

        override suspend fun verificarSalud(urlBase: String): ResultadoSalud = salud

        override suspend fun enviarLatido(
            urlBase: String,
            tokenApp: String,
            latido: Latido
        ): ResultadoLatido {
            ultimoLatidoEnviado = latido
            return this.latido
        }
    }
}
