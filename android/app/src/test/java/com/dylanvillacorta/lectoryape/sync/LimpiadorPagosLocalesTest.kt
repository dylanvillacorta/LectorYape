package com.dylanvillacorta.lectoryape.sync

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class LimpiadorPagosLocalesTest {

    @Test
    fun calcularCorteMsRestaExactamente24Horas() {
        val ahoraMs = 1_700_000_000_000L
        val esperado = ahoraMs - 86_400_000L

        assertEquals(esperado, LimpiadorPagosLocales.calcularCorteMs(ahoraMs))
    }

    @Test
    fun limpiarUsaRelojInyectadoYDevuelveCantidadBorrada() = runTest {
        val ahoraMs = 1_750_000_000_000L
        var corteRecibido: Long? = null
        val limpiador = LimpiadorPagosLocales(
            repositorio = RepositorioLimpiezaPagos { corte ->
                corteRecibido = corte
                3
            },
            reloj = RelojPublicador { ahoraMs }
        )

        val borrados = limpiador.limpiar()

        assertEquals(3, borrados)
        assertEquals(ahoraMs - 86_400_000L, corteRecibido)
    }
}
