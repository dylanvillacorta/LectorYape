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

    fun parsearMonto(montoCrudo: String?): BigDecimal? {
        val raw = montoCrudo?.trim() ?: return null
        if (raw.isEmpty()) return null
        val limpio = if (raw.contains('.')) {
            raw.replace(",", "")
        } else {
            raw.replace(",", ".")
        }
        return try {
            BigDecimal(limpio).setScale(2, RoundingMode.HALF_UP)
        } catch (_: NumberFormatException) {
            null
        }
    }

    fun formatearMontoSoles(montoCrudo: String?): String {
        val valor = parsearMonto(montoCrudo) ?: return "S/ --"
        return "S/ ${valor.toPlainString()}"
    }
}
