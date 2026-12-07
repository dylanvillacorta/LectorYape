package com.dylanvillacorta.lectoryape.ui

import com.dylanvillacorta.lectoryape.data.EstadoPago
import com.dylanvillacorta.lectoryape.data.PagoEntity
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FiltroPagosTest {

    @Test
    fun hoyYAyerSeCalculanEnZonaAmericaLimaIncluyendoMedianoche() {
        // 2026-12-07 00:15:00-05:00 (en UTC es 05:15:00Z del mismo dia; 23:45-05:00 del 06 ya es 04:45Z del 07 en UTC)
        val ahoraLima = ZonedDateTime.of(2026, 12, 7, 0, 15, 0, 0, CalculadoraFiltroPagos.ZONA_LIMA)
            .toInstant().toEpochMilli()

        val rangoHoy = CalculadoraFiltroPagos.calcularRango(PeriodoFiltro.Hoy, ahoraLima)
        val esperadoHoyInicio = ZonedDateTime.of(2026, 12, 7, 0, 0, 0, 0, CalculadoraFiltroPagos.ZONA_LIMA)
            .toInstant().toEpochMilli()
        val esperadoHoyFin = ZonedDateTime.of(2026, 12, 8, 0, 0, 0, 0, CalculadoraFiltroPagos.ZONA_LIMA)
            .toInstant().toEpochMilli() - 1L

        assertEquals(esperadoHoyInicio, rangoHoy.desdeMs)
        assertEquals(esperadoHoyFin, rangoHoy.hastaMs)
        assertEquals("Hoy (07/12/2026)", rangoHoy.etiqueta)

        // Un pago a las 2026-12-06 23:45-05:00 (ya era 2026-12-07 04:45 UTC) debe caer en Ayer, no en Hoy.
        val pagoAyerNoche = ZonedDateTime.of(2026, 12, 6, 23, 45, 0, 0, CalculadoraFiltroPagos.ZONA_LIMA)
            .toInstant().toEpochMilli()
        assertFalse(pagoAyerNoche in rangoHoy.desdeMs..rangoHoy.hastaMs)

        val rangoAyer = CalculadoraFiltroPagos.calcularRango(PeriodoFiltro.Ayer, ahoraLima)
        val esperadoAyerInicio = ZonedDateTime.of(2026, 12, 6, 0, 0, 0, 0, CalculadoraFiltroPagos.ZONA_LIMA)
            .toInstant().toEpochMilli()
        val esperadoAyerFin = esperadoHoyInicio - 1L

        assertEquals(esperadoAyerInicio, rangoAyer.desdeMs)
        assertEquals(esperadoAyerFin, rangoAyer.hastaMs)
        assertEquals("Ayer (06/12/2026)", rangoAyer.etiqueta)
        assertTrue(pagoAyerNoche in rangoAyer.desdeMs..rangoAyer.hastaMs)
    }

    @Test
    fun hoyYAyerEnLimiteDeMedianocheExactaCambianDeDia() {
        // 2026-12-06 23:59:59.999-05:00 -> todavia es 06/12
        val antesMedianoche = ZonedDateTime.of(2026, 12, 6, 23, 59, 59, 999_000_000, CalculadoraFiltroPagos.ZONA_LIMA)
            .toInstant().toEpochMilli()
        // 2026-12-07 00:00:00.000-05:00 -> ya es 07/12
        val enMedianoche = ZonedDateTime.of(2026, 12, 7, 0, 0, 0, 0, CalculadoraFiltroPagos.ZONA_LIMA)
            .toInstant().toEpochMilli()

        assertEquals("Hoy (06/12/2026)", CalculadoraFiltroPagos.calcularRango(PeriodoFiltro.Hoy, antesMedianoche).etiqueta)
        assertEquals("Hoy (07/12/2026)", CalculadoraFiltroPagos.calcularRango(PeriodoFiltro.Hoy, enMedianoche).etiqueta)
        assertEquals("Ayer (06/12/2026)", CalculadoraFiltroPagos.calcularRango(PeriodoFiltro.Ayer, enMedianoche).etiqueta)
    }

    @Test
    fun rangoPersonalizadoCalculaLimitesYValidaOrden() {
        val inicio = LocalDateTime.of(2026, 12, 5, 8, 30)
        val fin = LocalDateTime.of(2026, 12, 5, 20, 45)

        assertTrue(CalculadoraFiltroPagos.esRangoValido(inicio, fin))
        assertTrue(CalculadoraFiltroPagos.esRangoValido(inicio, inicio))
        assertFalse(CalculadoraFiltroPagos.esRangoValido(fin, inicio))

        val rango = CalculadoraFiltroPagos.calcularRango(
            PeriodoFiltro.Rango(inicio, fin),
            ahoraMs = 0L
        )
        val esperadoInicio = inicio.atZone(CalculadoraFiltroPagos.ZONA_LIMA).toInstant().toEpochMilli()
        val esperadoFin = fin.withSecond(59).withNano(999_000_000)
            .atZone(CalculadoraFiltroPagos.ZONA_LIMA).toInstant().toEpochMilli()

        assertEquals(esperadoInicio, rango.desdeMs)
        assertEquals(esperadoFin, rango.hastaMs)
        assertEquals("05/12/2026 08:30 - 05/12/2026 20:45", rango.etiqueta)
    }

    @Test
    fun calcularResumenSumaMontosValidosYCuentaPagosSinMonto() {
        val pagos = listOf(
            pagoConMonto("c1", "15.50"),
            pagoConMonto("c2", "24,50"),
            pagoConMonto("c3", null),
            pagoConMonto("c4", "  "),
            pagoConMonto("c5", "invalido"),
            pagoConMonto("c6", "10")
        )

        val resumen = CalculadoraFiltroPagos.calcularResumen(pagos)
        assertEquals(6, resumen.cantidad)
        assertEquals(BigDecimal("50.00"), resumen.sumaSoles)
        assertEquals(3, resumen.sinMonto)

        val vacio = CalculadoraFiltroPagos.calcularResumen(emptyList())
        assertEquals(0, vacio.cantidad)
        assertEquals(BigDecimal("0.00"), vacio.sumaSoles)
        assertEquals(0, vacio.sinMonto)
    }

    private fun pagoConMonto(clave: String, monto: String?): PagoEntity {
        return PagoEntity(
            clave = clave,
            notifKey = "k-$clave",
            postTime = 1_000L,
            remitente = "Remitente",
            monto = monto,
            textoCrudo = "crudo",
            estado = EstadoPago.PENDIENTE,
            guardadoEn = 1_000L
        )
    }
}
