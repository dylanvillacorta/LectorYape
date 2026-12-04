package com.dylanvillacorta.lectoryape.sync

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class LimpiadorPagosLocalesTest {

    @Test
    fun calcularCorteMsRestaExactamente10Dias() {
        val ahoraMs = 1_750_000_000_000L
        val esperado = ahoraMs - 10L * 86_400_000L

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
        assertEquals(ahoraMs - 864_000_000L, corteRecibido)
    }

    @Test
    fun corteDe10DiasRespetaLimiteExactoConRelojInyectado() = runTest {
        val baseAhoraMs = 1_750_000_000_000L
        val corteEnLimite = LimpiadorPagosLocales.calcularCorteMs(baseAhoraMs)
        val registros = mutableMapOf(
            "justo-en-limite" to corteEnLimite,
            "un-ms-antes" to corteEnLimite - 1L
        )

        val repo = RepositorioLimpiezaPagos { corte ->
            val aBorrar = registros.filterValues { it < corte }.keys.toList()
            aBorrar.forEach { registros.remove(it) }
            aBorrar.size
        }

        val limpiador = LimpiadorPagosLocales(
            repositorio = repo,
            reloj = RelojPublicador { baseAhoraMs }
        )

        assertEquals(1, limpiador.limpiar())
        assertEquals(setOf("justo-en-limite"), registros.keys)
    }
}
