package com.dylanvillacorta.lectoryape.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormateadorEventoPagoTest {

    @Test
    fun formateaFechaEnZonaAmericaLima() {
        // 2026-11-27T05:30:45Z -> 2026-11-27T00:30:45-05:00 (America/Lima)
        val epochMs = 1_795_757_445_000L
        assertEquals("27/11/2026 00:30:45", FormateadorEventoPago.formatearFechaLima(epochMs))
    }

    @Test
    fun formateaMontoEnSolesConDosDecimales() {
        assertEquals("S/ 25.00", FormateadorEventoPago.formatearMontoSoles("25"))
        assertEquals("S/ 25.50", FormateadorEventoPago.formatearMontoSoles("25.5"))
        assertEquals("S/ 1234.56", FormateadorEventoPago.formatearMontoSoles("1234.56"))
        assertEquals("S/ 1250.50", FormateadorEventoPago.formatearMontoSoles("1,250.50"))
        assertEquals("S/ 10.25", FormateadorEventoPago.formatearMontoSoles(" 10,25 "))
        assertEquals("S/ --", FormateadorEventoPago.formatearMontoSoles(null))
        assertEquals("S/ --", FormateadorEventoPago.formatearMontoSoles("   "))
        assertEquals("S/ --", FormateadorEventoPago.formatearMontoSoles("abc"))
    }
}
