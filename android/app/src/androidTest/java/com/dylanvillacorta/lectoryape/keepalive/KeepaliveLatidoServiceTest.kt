package com.dylanvillacorta.lectoryape.keepalive

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPruebaConexion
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
        context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @After
    fun tearDown() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.stopService(Intent(context, KeepaliveService::class.java))
        esperarCondicion(5_000L) { !KeepaliveService.estaCorriendo() }
        KeepaliveService.intervaloLatidoMsOverride = null
        KeepaliveService.retardoInicialLatidoMsOverride = null
        KeepaliveService.crearEnviadorLatidoParaPruebas = null
        context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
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

    @Test
    fun accionProbarConexionNoDuplicaBucleNiSobrescribeUltimoLatido() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configLocal = ConfiguracionLocal(context)
        val creacionesBucle = AtomicInteger(0)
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
        val configAdaptador = object : ConfiguracionLatido {
            override fun obtenerUrlServidor(): String = "https://pagos.ejemplo.com"
            override fun obtenerTokenApp(): String = "tok-test"
            override fun obtenerDeviceId(): String = configLocal.obtenerDeviceId()
            override fun guardarResultadoUltimoLatido(
                estado: EstadoUltimoLatido,
                detalle: String,
                ocurridoEnMs: Long
            ) {
                configLocal.guardarResultadoUltimoLatido(estado, detalle, ocurridoEnMs)
            }
        }
        val registradorFake = object : RegistradorLatido {
            override fun info(mensaje: String) = Unit
            override fun warn(mensaje: String) = Unit
        }

        KeepaliveService.intervaloLatidoMsOverride = 120L
        KeepaliveService.retardoInicialLatidoMsOverride = 20L
        KeepaliveService.crearEnviadorLatidoParaPruebas = {
            creacionesBucle.incrementAndGet()
            EnviadorLatido(
                configuracion = configAdaptador,
                cliente = clienteFake,
                contadorPendientes = { 0 },
                verificadorPermiso = { true },
                registrador = registradorFake
            )
        }

        // Arrancar y luego enviar multiples onStartCommand con ACTION_PROBAR_CONEXION.
        KeepaliveService.iniciar(context)
        assertTrue(esperarCondicion(5_000L) { envios.get() >= 1 })

        val intentPrueba = Intent(context, KeepaliveService::class.java).apply {
            action = KeepaliveService.ACTION_PROBAR_CONEXION
        }
        context.startForegroundService(intentPrueba)
        context.startForegroundService(intentPrueba)

        assertTrue(
            "ProbadorConexion debe registrar su propio resultado sin bloquear el bucle",
            esperarCondicion(5_000L) {
                val resPrueba = configLocal.obtenerResultadoPruebaConexion()
                resPrueba != null && resPrueba.estado == EstadoPruebaConexion.ERROR
            }
        )
        assertTrue(esperarCondicion(5_000L) { envios.get() >= 3 })

        assertEquals(
            "Solo debe haberse creado un bucle de latido pese a multiples onStartCommand",
            1,
            creacionesBucle.get()
        )
        val ultimoLatido = configLocal.obtenerResultadoUltimoLatido()
        assertTrue(ultimoLatido != null && ultimoLatido.estado == EstadoUltimoLatido.EXITO)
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
