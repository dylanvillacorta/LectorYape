package com.dylanvillacorta.lectoryape.ui

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Formatea fechas en zona America/Lima y montos en soles (S/ con 2 decimales) para el visor.
 */
object FormateadorEventoPago {

    private val ZONA_LIMA: ZoneId = ZoneId.of("America/Lima")
    private val FORMATTER_FECHA_LIMA: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")

    fun formatearFechaLima(epochMs: Long): String {
        return Instant.ofEpochMilli(epochMs)
            .atZone(ZONA_LIMA)
            .format(FORMATTER_FECHA_LIMA)
    }

    fun formatearMontoSoles(montoCrudo: String?): String {
        val limpio = montoCrudo?.trim()?.replace(",", ".") ?: return "S/ --"
        if (limpio.isEmpty()) return "S/ --"
        return try {
            val valor = BigDecimal(limpio).setScale(2, RoundingMode.HALF_UP)
            "S/ ${valor.toPlainString()}"
        } catch (_: NumberFormatException) {
            "S/ --"
        }
    }
}
