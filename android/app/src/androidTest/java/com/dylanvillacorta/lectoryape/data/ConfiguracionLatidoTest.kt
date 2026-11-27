package com.dylanvillacorta.lectoryape.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConfiguracionLatidoTest {

    @Before
    fun limpiarPreferencias() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(ConfiguracionLocal.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun guardaYObservaResultadoUltimoLatido() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = ConfiguracionLocal(context)

        assertNull(config.obtenerResultadoUltimoLatido())

        config.guardarResultadoUltimoLatido(
            estado = EstadoUltimoLatido.EXITO,
            detalle = "Latido OK",
            ocurridoEnMs = 1_700_000_000_000L
        )
        val leido = config.obtenerResultadoUltimoLatido()
        assertNotNull(leido)
        assertEquals(EstadoUltimoLatido.EXITO, leido!!.estado)
        assertEquals("Latido OK", leido.detalle)
        assertEquals(1_700_000_000_000L, leido.ocurridoEnMs)

        config.guardarResultadoUltimoLatido(
            estado = EstadoUltimoLatido.ERROR,
            detalle = "Latido fallido",
            ocurridoEnMs = 1_700_000_300_000L
        )
        val observado = config.observarResultadoUltimoLatido().first()
        assertNotNull(observado)
        assertEquals(EstadoUltimoLatido.ERROR, observado!!.estado)
        assertEquals("Latido fallido", observado.detalle)
        assertEquals(1_700_000_300_000L, observado.ocurridoEnMs)
    }
}
