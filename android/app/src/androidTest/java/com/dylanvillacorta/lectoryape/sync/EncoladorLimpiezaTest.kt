package com.dylanvillacorta.lectoryape.sync

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.LectorYapeDatabase
import com.dylanvillacorta.lectoryape.data.PagoEntity
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EncoladorLimpiezaTest {

    @Test
    fun solicitudEsPeriodicaCada24HorasSinRestriccionDeRed() {
        val request = EncoladorLimpieza.crearSolicitud()
        val spec = request.workSpec

        assertTrue(spec.isPeriodic)
        assertEquals(TimeUnit.HOURS.toMillis(24), spec.intervalDuration)
        assertEquals(NetworkType.NOT_REQUIRED, spec.constraints.requiredNetworkType)
    }

    @Test
    fun programarRegistraTrabajoUnicoConPoliticaKeep() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO).result.get()

        try {
            EncoladorLimpieza.programar(context)
            val umbralPeriodoMs = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(1)
            assertTrue(
                "El trabajo periodico debio quedar encolado para el siguiente periodo de 24h",
                esperarCondicion(timeoutMs = 10_000) {
                    val info = wm.getWorkInfosForUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO)
                        .get()
                        .firstOrNull()
                    info != null &&
                        info.state == WorkInfo.State.ENQUEUED &&
                        info.nextScheduleTimeMillis > umbralPeriodoMs
                }
            )

            val primeraConsulta = wm.getWorkInfosForUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO).get()
            assertEquals(1, primeraConsulta.size)
            val primero = primeraConsulta.first()

            Thread.sleep(100)

            EncoladorLimpieza.programar(context)
            val segundaConsulta = wm.getWorkInfosForUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO).get()
            assertEquals(1, segundaConsulta.size)
            val segundo = segundaConsulta.first()
            assertEquals(primero.id, segundo.id)
            assertEquals(primero.nextScheduleTimeMillis, segundo.nextScheduleTimeMillis)
            assertEquals(TimeUnit.HOURS.toMillis(24), segundo.periodicityInfo?.repeatIntervalMillis)
            assertTrue(segundaConsulta.none { it.state == WorkInfo.State.FAILED })
        } finally {
            wm.cancelUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO).result.get()
        }
    }

    @Test
    fun workerDevuelveRetrySinCrashAnteFalloDeRoom() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val wm = WorkManager.getInstance(context)
        val intentos = AtomicInteger(0)
        val request = OneTimeWorkRequestBuilder<LimpiezaPagosWorker>().build()

        LimpiezaPagosWorker.repositorioParaPruebas = RepositorioLimpiezaPagos {
            intentos.incrementAndGet()
            throw SQLiteException("Fallo simulado de Room en worker")
        }

        try {
            wm.enqueue(request).result.get()

            assertTrue(
                "El worker debio ejecutarse y reprogramarse con Result.retry() sin fallar",
                esperarCondicion(timeoutMs = 10_000) {
                    val info = wm.getWorkInfoById(request.id).get()
                    intentos.get() >= 1 &&
                        info != null &&
                        info.state == WorkInfo.State.ENQUEUED &&
                        info.runAttemptCount >= 1
                }
            )
            val info = wm.getWorkInfoById(request.id).get()!!
            assertEquals(WorkInfo.State.ENQUEUED, info.state)
            assertTrue(info.runAttemptCount >= 1)
        } finally {
            LimpiezaPagosWorker.repositorioParaPruebas = null
            wm.cancelWorkById(request.id).result.get()
        }
    }

    @Test
    fun workerEjecutaLimpiezaEnRoomRealYConservaPendientes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val wm = WorkManager.getInstance(context)
        val db = LectorYapeDatabase.getInstance(context)
        val dao = db.pagoDao()
        val ahoraMs = System.currentTimeMillis()
        val onceDiasMs = 11L * 24L * 60L * 60L * 1000L

        val request = OneTimeWorkRequestBuilder<LimpiezaPagosWorker>().build()
        try {
            runBlocking {
                db.clearAllTables()
                dao.guardarYConfirmar(
                    PagoEntity(
                        clave = "worker-pub-viejo",
                        notifKey = "0|yape|worker-pub-viejo",
                        postTime = ahoraMs - onceDiasMs,
                        remitente = "Ana",
                        monto = "10.00",
                        textoCrudo = "Yape! Ana te envio S/ 10.00",
                        estado = EstadoPago.PUBLICADO,
                        guardadoEn = ahoraMs - onceDiasMs,
                        publicadoEn = ahoraMs - onceDiasMs,
                        seqServidor = 1L
                    )
                )
                dao.guardarYConfirmar(
                    PagoEntity(
                        clave = "worker-pend-viejo",
                        notifKey = "0|yape|worker-pend-viejo",
                        postTime = ahoraMs - onceDiasMs,
                        remitente = "Luis",
                        monto = "20.00",
                        textoCrudo = "Yape! Luis te envio S/ 20.00",
                        estado = EstadoPago.PENDIENTE,
                        guardadoEn = ahoraMs - onceDiasMs,
                        publicadoEn = null,
                        seqServidor = null
                    )
                )
            }

            wm.enqueue(request).result.get()
            assertTrue(
                "El worker de limpieza debio completar con SUCCEEDED",
                esperarCondicion(timeoutMs = 10_000) {
                    wm.getWorkInfoById(request.id).get()?.state == WorkInfo.State.SUCCEEDED
                }
            )

            runBlocking {
                assertNull(dao.obtenerPorClave("worker-pub-viejo"))
                assertNotNull(dao.obtenerPorClave("worker-pend-viejo"))
            }
        } finally {
            wm.cancelWorkById(request.id).result.get()
            db.clearAllTables()
        }
    }

    private fun esperarCondicion(timeoutMs: Long, condicion: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condicion()) return true
            Thread.sleep(100)
        }
        return condicion()
    }
}
