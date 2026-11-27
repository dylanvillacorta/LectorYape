package com.dylanvillacorta.lectoryape.keepalive

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dylanvillacorta.lectoryape.data.EstadoUltimoLatido
import com.dylanvillacorta.lectoryape.net.ClienteServidor
import com.dylanvillacorta.lectoryape.net.Latido
import com.dylanvillacorta.lectoryape.net.PagoNuevo
import com.dylanvillacorta.lectoryape.net.ResultadoEnvioPago
import com.dylanvillacorta.lectoryape.net.ResultadoLatido
import com.dylanvillacorta.lectoryape.net.ResultadoSalud
import com.dylanvillacorta.lectoryape.sync.ConfiguracionLatido
import com.dylanvillacorta.lectoryape.sync.EnviadorLatido
import com.dylanvillacorta.lectoryape.sync.RegistradorLatido
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeepaliveLatidoServiceTest {

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.stopService(Intent(context, KeepaliveService::class.java))
        esperarCondicion(5_000L) { !KeepaliveService.estaCorriendo() }
    }

    @After
    fun tearDown() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.stopService(Intent(context, KeepaliveService::class.java))
        esperarCondicion(5_000L) { !KeepaliveService.estaCorriendo() }
        KeepaliveService.intervaloLatidoMsOverride = null
        KeepaliveService.retardoInicialLatidoMsOverride = null
        KeepaliveService.crearEnviadorLatidoParaPruebas = null
    }

    @Test
    fun servicioEnviaLatidosEnBucleYSeCancelaEnOnDestroy() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val envios = AtomicInteger(0)
        val clienteFake = object : ClienteServidor {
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
                envios.incrementAndGet()
                return ResultadoLatido.Ok
            }
        }
        val configFake = object : ConfiguracionLatido {
            override fun obtenerUrlServidor(): String = "https://pagos.ejemplo.com"
            override fun obtenerTokenApp(): String = "tok-test"
            override fun obtenerDeviceId(): String = "dev-test"
            override fun guardarResultadoUltimoLatido(
                estado: EstadoUltimoLatido,
                detalle: String,
                ocurridoEnMs: Long
            ) = Unit
        }
        val registradorFake = object : RegistradorLatido {
            override fun info(mensaje: String) = Unit
            override fun warn(mensaje: String) = Unit
        }

        KeepaliveService.intervaloLatidoMsOverride = 120L
        KeepaliveService.retardoInicialLatidoMsOverride = 20L
        KeepaliveService.crearEnviadorLatidoParaPruebas = {
            EnviadorLatido(
                configuracion = configFake,
                cliente = clienteFake,
                contadorPendientes = { 3 },
                verificadorPermiso = { true },
                registrador = registradorFake
            )
        }

        // Arrancar dos veces no debe duplicar el bucle.
        KeepaliveService.iniciar(context)
        KeepaliveService.iniciar(context)

        assertTrue(
            "KeepaliveService debe enviar al menos 2 latidos con intervalo corto",
            esperarCondicion(5_000L) { envios.get() >= 2 }
        )

        context.stopService(Intent(context, KeepaliveService::class.java))
        assertTrue(
            "KeepaliveService debe detenerse en onDestroy",
            esperarCondicion(5_000L) { !KeepaliveService.estaCorriendo() }
        )

        val conteoAlDetener = envios.get()
        Thread.sleep(350L)
        assertEquals(
            "El bucle de latido debe quedar cancelado tras onDestroy",
            conteoAlDetener,
            envios.get()
        )
    }

    private fun esperarCondicion(timeoutMs: Long, condicion: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condicion()) return true
            Thread.sleep(50)
        }
        return condicion()
    }
}
