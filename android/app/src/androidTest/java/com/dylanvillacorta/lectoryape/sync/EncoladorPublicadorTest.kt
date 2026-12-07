package com.dylanvillacorta.lectoryape.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal
import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.IdempotenciaPagos
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import com.dylanvillacorta.lectoryape.data.PagoEntity
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EncoladorPublicadorTest {

    @Test
    fun solicitudTieneRestriccionDeRedYBackoffExponencial() {
        val request = EncoladorPublicador.crearSolicitud()
        val spec = request.workSpec

        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertTrue(spec.expedited)
        assertEquals(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST, spec.outOfQuotaPolicy)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(30_000L, spec.backoffDelayDuration)
    }

    @Test
    fun encolarRegistraTrabajoUnicoEnWorkManager() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(EncoladorPublicador.NOMBRE_TRABAJO_UNICO).result.get()

        EncoladorPublicador.encolar(context)
        EncoladorPublicador.encolar(context)

        val infos = wm.getWorkInfosForUniqueWork(EncoladorPublicador.NOMBRE_TRABAJO_UNICO).get()

        assertTrue(infos.isNotEmpty())
        assertTrue(infos.none { it.state == WorkInfo.State.FAILED })
        wm.cancelUniqueWork(EncoladorPublicador.NOMBRE_TRABAJO_UNICO).result.get()
    }

    @Test
    fun configuracionLocalPersisteYLimpiaUltimoErrorPublicacion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = ConfiguracionLocal(context)
        config.limpiarUltimoErrorPublicacion()

        assertNull(config.obtenerUltimoErrorPublicacion())

        config.guardarUltimoErrorPublicacion(
            clavePago = "clave-abc",
            codigoHttp = 400,
            detalle = "monto invalido",
            ocurridoEnMs = 123456L
        )

        val guardado = config.obtenerUltimoErrorPublicacion()
        assertNotNull(guardado)
        assertEquals("clave-abc", guardado!!.clavePago)
        assertEquals(400, guardado.codigoHttp)
        assertEquals("monto invalido", guardado.detalle)
        assertEquals(123456L, guardado.ocurridoEnMs)

        config.limpiarUltimoErrorPublicacion()
        assertNull(config.obtenerUltimoErrorPublicacion())
    }

    @Test
    fun publicadorExpeditoPublicaPagoPendienteEnApi33SinEsperar10Segundos() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = LectorYapeDatabase.getInstance(context)
        val dao = db.pagoDao()
        val config = ConfiguracionLocal(context)
        val wm = WorkManager.getInstance(context)

        val urlAnterior = config.obtenerUrlServidor() ?: ""
        val tokenAnterior = config.obtenerTokenApp() ?: ""

        val servidorActivo = AtomicBoolean(true)
        val serverSocket = ServerSocket(0)
        val hiloServidor = Thread {
            while (servidorActivo.get()) {
                val client = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                client.use { socket ->
                    val input = BufferedInputStream(socket.getInputStream())
                    val headerBytes = ByteArrayOutputStream()
                    var state = 0
                    while (true) {
                        val b = input.read()
                        if (b == -1) break
                        headerBytes.write(b)
                        if (state == 0 && b == '\r'.code) state = 1
                        else if (state == 1 && b == '\n'.code) state = 2
                        else if (state == 2 && b == '\r'.code) state = 3
                        else if (state == 3 && b == '\n'.code) break
                        else state = if (b == '\r'.code) 1 else 0
                    }
                    val headers = headerBytes.toString(Charsets.UTF_8.name())
                    val contentLength = headers.lineSequence()
                        .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                        ?.substringAfter(":")
                        ?.trim()
                        ?.toIntOrNull()
                        ?: 0
                    var remaining = contentLength
                    val discard = ByteArray(1024)
                    while (remaining > 0) {
                        val n = input.read(discard, 0, minOf(discard.size, remaining))
                        if (n <= 0) break
                        remaining -= n
                    }
                    val body = """{"seq":1,"duplicado":false}"""
                    val bodyBytes = body.toByteArray(Charsets.UTF_8)
                    val response = buildString {
                        append("HTTP/1.1 201 Created\r\n")
                        append("Content-Type: application/json\r\n")
                        append("Content-Length: ${bodyBytes.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    socket.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
                    socket.getOutputStream().write(bodyBytes)
                    socket.getOutputStream().flush()
                }
            }
        }
        hiloServidor.start()

        try {
            wm.cancelUniqueWork(EncoladorPublicador.NOMBRE_TRABAJO_UNICO).result.get()
            db.clearAllTables()
            config.limpiarUltimoErrorPublicacion()
            config.guardarUrlServidor("http://localhost:${serverSocket.localPort}")
            config.guardarTokenApp("test-token-expedito-0123456789abcdef")

            val postTime = System.currentTimeMillis()
            val notifKey = "0|com.bcp.innovacxion.yapeapp|1|null|$postTime"
            val clave = IdempotenciaPagos.calcularClave(
                deviceId = config.obtenerDeviceId(),
                notifKey = notifKey,
                postTime = postTime
            )
            runBlocking {
                dao.guardarYConfirmar(
                    PagoEntity(
                        clave = clave,
                        notifKey = notifKey,
                        postTime = postTime,
                        remitente = "Marta Rio*",
                        monto = "15.00",
                        codigo = "264",
                        esquema = "YAPE_PAGO_CON_CODIGO_V1",
                        textoCrudo = "Marta Rio* te envió un pago por S/ 15.00. El cód. de seguridad es: 264",
                        estado = EstadoPago.PENDIENTE,
                        guardadoEn = postTime
                    )
                )
            }

            EncoladorPublicador.encolar(context)

            val deadline = System.currentTimeMillis() + 8_000L
            var publicado = false
            while (System.currentTimeMillis() < deadline) {
                val pago = runBlocking { dao.obtenerPorClave(clave) }
                if (pago?.estado == EstadoPago.PUBLICADO && pago.seqServidor == 1L) {
                    publicado = true
                    break
                }
                Thread.sleep(150)
            }
            assertTrue("El worker expedito debio publicar el pago sin esperar 10 s", publicado)
        } finally {
            servidorActivo.set(false)
            runCatching { serverSocket.close() }
            hiloServidor.join(1000)
            wm.cancelUniqueWork(EncoladorPublicador.NOMBRE_TRABAJO_UNICO).result.get()
            db.clearAllTables()
            config.limpiarUltimoErrorPublicacion()
            config.guardarUrlServidor(urlAnterior)
            config.guardarTokenApp(tokenAnterior)
        }
    }
}
