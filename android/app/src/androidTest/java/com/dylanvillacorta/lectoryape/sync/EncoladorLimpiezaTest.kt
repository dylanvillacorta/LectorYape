package com.dylanvillacorta.lectoryape.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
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

        EncoladorLimpieza.programar(context)
        val primeraConsulta = wm.getWorkInfosForUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO).get()
        assertEquals(1, primeraConsulta.size)
        val idOriginal = primeraConsulta.first().id

        EncoladorLimpieza.programar(context)
        val segundaConsulta = wm.getWorkInfosForUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO).get()
        assertEquals(1, segundaConsulta.size)
        assertEquals(idOriginal, segundaConsulta.first().id)
        assertTrue(segundaConsulta.none { it.state == WorkInfo.State.FAILED })

        wm.cancelUniqueWork(EncoladorLimpieza.NOMBRE_TRABAJO_PERIODICO).result.get()
    }
}
