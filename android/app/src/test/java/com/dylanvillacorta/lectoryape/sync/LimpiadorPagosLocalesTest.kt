package com.dylanvillacorta.lectoryape.sync

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class LimpiadorPagosLocalesTest {

    @Test
    fun calcularCorteMsRestaExactamente10DiasEnAmericaLima() {
        val lima = ZoneId.of("America/Lima")
        // 26/11/2026 23:30:00-05:00 en Lima (ya es 27/11 en UTC)
        val ahoraLima = ZonedDateTime.of(2026, 11, 26, 23, 30, 0, 0, lima)
        val esperadoLima = ZonedDateTime.of(2026, 11, 16, 23, 30, 0, 0, lima)

        val ahoraMs = ahoraLima.toInstant().toEpochMilli()
        val esperadoMs = esperadoLima.toInstant().toEpochMilli()

        assertEquals(esperadoMs, LimpiadorPagosLocales.calcularCorteMs(ahoraMs))
        assertEquals(ahoraMs - 10L * 86_400_000L, LimpiadorPagosLocales.calcularCorteMs(ahoraMs))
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
