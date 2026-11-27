package com.dylanvillacorta.lectoryape.sync

import com.dylanvillacorta.lectoryape.data.EstadoUltimoLatido
import com.dylanvillacorta.lectoryape.net.ClienteServidor
import com.dylanvillacorta.lectoryape.net.Latido
import com.dylanvillacorta.lectoryape.net.PagoNuevo
import com.dylanvillacorta.lectoryape.net.ResultadoEnvioPago
import com.dylanvillacorta.lectoryape.net.ResultadoLatido
import com.dylanvillacorta.lectoryape.net.ResultadoSalud
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EnviadorLatidoTest {

    @Test
    fun politicaDecideEnviarSoloConUrlYTokenNoVacios() {
        assertFalse(PoliticaLatido.debeEnviarLatido(null, "tok"))
        assertFalse(PoliticaLatido.debeEnviarLatido("   ", "tok"))
        assertFalse(PoliticaLatido.debeEnviarLatido("https://yape.ejemplo.com", null))
        assertFalse(PoliticaLatido.debeEnviarLatido("https://yape.ejemplo.com", "  "))
        assertTrue(PoliticaLatido.debeEnviarLatido("https://yape.ejemplo.com", "tok"))
        assertEquals(300_000L, PoliticaLatido.INTERVALO_LATIDO_MS)
    }

    @Test
    fun politicaConstruyeLatidoYNormalizaPendientesNegativos() {
        val latido = PoliticaLatido.construirLatido(
            deviceId = "dev-1",
            versionApp = "0.1.0",
            pendientes = -3,
            permisoNotificaciones = true
        )
        assertEquals("dev-1", latido.deviceId)
        assertEquals("0.1.0", latido.versionApp)
        assertEquals(0, latido.pendientes)
        assertTrue(latido.permisoNotificaciones)
    }

    @Test
    fun omitidoSinFalloCuandoFaltaUrlOToken() = runTest {
        val config = FakeConfiguracionLatido(url = null, token = "tok-secreto")
        val cliente = FakeClienteLatido()
        val logger = FakeRegistradorLatido()
        val enviador = EnviadorLatido(
            configuracion = config,
            cliente = cliente,
            contadorPendientes = { 5 },
            verificadorPermiso = { true },
            reloj = { 1_000L },
            registrador = logger
        )

        val resultado = enviador.enviarUnaVez("0.1.0")
        assertEquals(ResultadoCicloLatido.OmitidoSinConfiguracion, resultado)
        assertEquals(0, cliente.llamadasLatido)
        assertNull(config.ultimoEstado)
    }

    @Test
    fun enviaLatidoExitosoGuardaHoraYEstadoSinRegistrarToken() = runTest {
        val tokenSecreto = "super-token-secreto-123456"
        val config = FakeConfiguracionLatido(
            url = "https://pagos.ejemplo.com",
            token = tokenSecreto,
            deviceId = "dev-abc"
        )
        val cliente = FakeClienteLatido(respuesta = ResultadoLatido.Ok)
        val logger = FakeRegistradorLatido()
        val enviador = EnviadorLatido(
            configuracion = config,
            cliente = cliente,
            contadorPendientes = { 4 },
            verificadorPermiso = { true },
            reloj = { 123_456L },
            registrador = logger
        )

        val resultado = enviador.enviarUnaVez("0.1.0")
        assertTrue(resultado is ResultadoCicloLatido.Enviado)
        val enviado = resultado as ResultadoCicloLatido.Enviado
        assertEquals(EstadoUltimoLatido.EXITO, enviado.estado)
        assertEquals(123_456L, enviado.ocurridoEnMs)

        assertEquals(1, cliente.llamadasLatido)
        assertEquals(Latido("dev-abc", "0.1.0", 4, true), cliente.ultimoLatido)
        assertEquals(EstadoUltimoLatido.EXITO, config.ultimoEstado)
        assertEquals(123_456L, config.ultimaHoraMs)
        assertTrue(logger.mensajesInfo.isNotEmpty())
        assertTrue(logger.mensajesInfo.none { it.contains(tokenSecreto) })
        assertFalse(config.ultimoDetalle!!.contains(tokenSecreto))
    }

    @Test
    fun falloTransitorioNoSeReintentaYRegistraErrorSinToken() = runTest {
        val tokenSecreto = "token-no-loguear"
        val config = FakeConfiguracionLatido(
            url = "https://pagos.ejemplo.com",
            token = tokenSecreto
        )
        val cliente = FakeClienteLatido(
            respuesta = ResultadoLatido.ErrorTransitorio("SocketTimeoutException", null)
        )
        val logger = FakeRegistradorLatido()
        val enviador = EnviadorLatido(
            configuracion = config,
            cliente = cliente,
            contadorPendientes = { 2 },
            verificadorPermiso = { false },
            reloj = { 50_000L },
            registrador = logger
        )

        val resultado = enviador.enviarUnaVez("0.1.0") as ResultadoCicloLatido.Enviado
        assertEquals(EstadoUltimoLatido.ERROR, resultado.estado)
        assertEquals(1, cliente.llamadasLatido)
        assertEquals(EstadoUltimoLatido.ERROR, config.ultimoEstado)
        assertEquals(50_000L, config.ultimaHoraMs)
        assertTrue(logger.mensajesWarn.single().contains("SocketTimeoutException"))
        assertFalse(logger.mensajesWarn.single().contains(tokenSecreto))
    }

    @Test
    fun falloPermanenteNoSeReintentaYRegistraError() = runTest {
        val config = FakeConfiguracionLatido(
            url = "https://pagos.ejemplo.com",
            token = "tok"
        )
        val cliente = FakeClienteLatido(
            respuesta = ResultadoLatido.ErrorPermanente(401, "Token invalido")
        )
        val logger = FakeRegistradorLatido()
        val enviador = EnviadorLatido(
            configuracion = config,
            cliente = cliente,
            contadorPendientes = { 0 },
            verificadorPermiso = { true },
            reloj = { 60_000L },
            registrador = logger
        )

        val resultado = enviador.enviarUnaVez("0.1.0") as ResultadoCicloLatido.Enviado
        assertEquals(EstadoUltimoLatido.ERROR, resultado.estado)
        assertEquals(1, cliente.llamadasLatido)
        assertTrue(resultado.detalle.contains("401"))
        assertTrue(logger.mensajesWarn.single().contains("401"))
    }

    @Test
    fun excepcionInesperadaSeCapturaYGuardaErrorSinPropagar() = runTest {
        val config = FakeConfiguracionLatido(
            url = "https://pagos.ejemplo.com",
            token = "tok"
        )
        val logger = FakeRegistradorLatido()
        val enviador = EnviadorLatido(
            configuracion = config,
            cliente = FakeClienteLatido(),
            contadorPendientes = { error("fallo en Room") },
            verificadorPermiso = { true },
            reloj = { 70_000L },
            registrador = logger
        )

        val resultado = enviador.enviarUnaVez("0.1.0") as ResultadoCicloLatido.Enviado
        assertEquals(EstadoUltimoLatido.ERROR, resultado.estado)
        assertEquals(70_000L, config.ultimaHoraMs)
        assertTrue(resultado.detalle.contains("IllegalStateException"))
    }

    @Test
    fun bucleEnviaPocoDespuesDeArrancarYRepiteCadaIntervaloHastaCancelar() = runTest {
        val config = FakeConfiguracionLatido(
            url = "https://pagos.ejemplo.com",
            token = "tok"
        )
        val cliente = FakeClienteLatido(respuesta = ResultadoLatido.Ok)
        var tiempoActual = 0L
        val enviador = EnviadorLatido(
            configuracion = config,
            cliente = cliente,
            contadorPendientes = { 1 },
            verificadorPermiso = { true },
            reloj = { tiempoActual },
            registrador = FakeRegistradorLatido()
        )

        val job = launch {
            enviador.ejecutarBucle(
                versionApp = "0.1.0",
                intervaloMs = 300_000L,
                retardoInicialMs = 2_000L
            )
        }

        runCurrent()
        assertEquals(0, cliente.llamadasLatido)

        advanceTimeBy(2_000L)
        tiempoActual = 2_000L
        runCurrent()
        assertEquals(1, cliente.llamadasLatido)

        advanceTimeBy(300_000L)
        tiempoActual = 302_000L
        runCurrent()
        assertEquals(2, cliente.llamadasLatido)

        advanceTimeBy(300_000L)
        tiempoActual = 602_000L
        runCurrent()
        assertEquals(3, cliente.llamadasLatido)

        job.cancel()
        advanceTimeBy(600_000L)
        runCurrent()
        assertEquals(3, cliente.llamadasLatido)
    }

    @Test
    fun falloDeRedO500EnUnCicloNoSeReintentaYElSiguienteCicloRecuperaExito() = runTest {
        val respuestas = ArrayDeque(
            listOf(
                ResultadoLatido.ErrorTransitorio("Error HTTP 500", 500),
                ResultadoLatido.Ok
            )
        )
        val config = FakeConfiguracionLatido(
            url = "https://pagos.ejemplo.com",
            token = "tok"
        )
        val cliente = object : ClienteServidor {
            var llamadasLatido = 0
            override suspend fun enviarPago(
                urlBase: String,
                tokenApp: String,
                pago: PagoNuevo
            ): ResultadoEnvioPago = ResultadoEnvioPago.Exito(1L, false)

            override suspend fun verificarSalud(urlBase: String): ResultadoSalud = ResultadoSalud.Ok

            override suspend fun enviarLatido(
                urlBase: String,
                tokenApp: String,
                latido: Latido
            ): ResultadoLatido {
                llamadasLatido++
                return respuestas.removeFirst()
            }
        }
        var tiempoActual = 0L
        val enviador = EnviadorLatido(
            configuracion = config,
            cliente = cliente,
            contadorPendientes = { 2 },
            verificadorPermiso = { true },
            reloj = { tiempoActual },
            registrador = FakeRegistradorLatido()
        )

        val job = launch {
            enviador.ejecutarBucle(
                versionApp = "0.1.0",
                intervaloMs = 300_000L,
                retardoInicialMs = 2_000L
            )
        }

        advanceTimeBy(2_000L)
        tiempoActual = 2_000L
        runCurrent()
        assertEquals(1, cliente.llamadasLatido)
        assertEquals(EstadoUltimoLatido.ERROR, config.ultimoEstado)

        // No debe haber reintentos antes de cumplirse los 5 minutos.
        advanceTimeBy(299_000L)
        runCurrent()
        assertEquals(1, cliente.llamadasLatido)

        advanceTimeBy(1_000L)
        tiempoActual = 302_000L
        runCurrent()
        assertEquals(2, cliente.llamadasLatido)
        assertEquals(EstadoUltimoLatido.EXITO, config.ultimoEstado)
        assertEquals(302_000L, config.ultimaHoraMs)

        job.cancel()
    }

    @Test
    fun excepcionAlLeerConfiguracionSeCapturaYNoRompeElBucle() = runTest {
        var fallarLecturaToken = true
        var estadoGuardado: EstadoUltimoLatido? = null
        val config = object : ConfiguracionLatido {
            override fun obtenerUrlServidor(): String = "https://pagos.ejemplo.com"
            override fun obtenerTokenApp(): String {
                if (fallarLecturaToken) {
                    throw IllegalStateException("Keystore ocupado")
                }
                return "tok-valido"
            }
            override fun obtenerDeviceId(): String = "dev-test"
            override fun guardarResultadoUltimoLatido(
                estado: EstadoUltimoLatido,
                detalle: String,
                ocurridoEnMs: Long
            ) {
                estadoGuardado = estado
            }
        }
        val cliente = FakeClienteLatido(respuesta = ResultadoLatido.Ok)
        val enviador = EnviadorLatido(
            configuracion = config,
            cliente = cliente,
            contadorPendientes = { 0 },
            verificadorPermiso = { true },
            reloj = { 10_000L },
            registrador = FakeRegistradorLatido()
        )

        val job = launch {
            enviador.ejecutarBucle(
                versionApp = "0.1.0",
                intervaloMs = 300_000L,
                retardoInicialMs = 2_000L
            )
        }

        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(0, cliente.llamadasLatido)
        assertEquals(EstadoUltimoLatido.ERROR, estadoGuardado)

        fallarLecturaToken = false
        advanceTimeBy(300_000L)
        runCurrent()
        assertEquals(1, cliente.llamadasLatido)
        assertEquals(EstadoUltimoLatido.EXITO, estadoGuardado)

        job.cancel()
    }

    private class FakeConfiguracionLatido(
        private val url: String?,
        private val token: String?,
        private val deviceId: String = "dev-test"
    ) : ConfiguracionLatido {
        var ultimoEstado: EstadoUltimoLatido? = null
        var ultimoDetalle: String? = null
        var ultimaHoraMs: Long? = null

        override fun obtenerUrlServidor(): String? = url
        override fun obtenerTokenApp(): String? = token
        override fun obtenerDeviceId(): String = deviceId
        override fun guardarResultadoUltimoLatido(
            estado: EstadoUltimoLatido,
            detalle: String,
            ocurridoEnMs: Long
        ) {
            ultimoEstado = estado
            ultimoDetalle = detalle
            ultimaHoraMs = ocurridoEnMs
        }
    }

    private class FakeClienteLatido(
        private val respuesta: ResultadoLatido = ResultadoLatido.Ok
    ) : ClienteServidor {
        var llamadasLatido = 0
        var ultimoLatido: Latido? = null

        override suspend fun enviarPago(
            urlBase: String,
            tokenApp: String,
            pago: PagoNuevo
        ): ResultadoEnvioPago = ResultadoEnvioPago.Exito(1L, false)

        override suspend fun verificarSalud(urlBase: String): ResultadoSalud = ResultadoSalud.Ok

        override suspend fun enviarLatido(
            urlBase: String,
            tokenApp: String,
            latido: Latido
        ): ResultadoLatido {
            llamadasLatido++
            ultimoLatido = latido
            return respuesta
        }
    }

    private class FakeRegistradorLatido : RegistradorLatido {
        val mensajesInfo = mutableListOf<String>()
        val mensajesWarn = mutableListOf<String>()

        override fun info(mensaje: String) {
            mensajesInfo += mensaje
        }

        override fun warn(mensaje: String) {
            mensajesWarn += mensaje
        }
    }
}
