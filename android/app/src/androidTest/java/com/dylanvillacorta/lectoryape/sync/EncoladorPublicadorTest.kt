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
}
