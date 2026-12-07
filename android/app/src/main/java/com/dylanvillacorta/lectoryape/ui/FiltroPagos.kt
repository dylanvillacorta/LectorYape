package com.dylanvillacorta.lectoryape.ui

import com.dylanvillacorta.lectoryape.data.PagoEntity
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Opciones de filtro de periodo para el visor de eventos.
 */
sealed interface PeriodoFiltro {
    data object Hoy : PeriodoFiltro
    data object Ayer : PeriodoFiltro
    data class Rango(
        val inicio: LocalDateTime,
        val fin: LocalDateTime
    ) : PeriodoFiltro
}

data class RangoTiempo(
    val desdeMs: Long,
    val hastaMs: Long,
    val etiqueta: String
)

data class ResumenPagos(
    val cantidad: Int,
    val sumaSoles: BigDecimal,
    val sinMonto: Int
)

/**
 * Logica pura de calculo de limites en America/Lima y resumen de pagos para el visor.
 */
object CalculadoraFiltroPagos {

    val ZONA_LIMA: ZoneId = ZoneId.of("America/Lima")
    private val FORMATTER_FECHA: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private val FORMATTER_FECHA_HORA: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

    fun calcularRango(periodo: PeriodoFiltro, ahoraMs: Long): RangoTiempo {
        val hoy = Instant.ofEpochMilli(ahoraMs).atZone(ZONA_LIMA).toLocalDate()
        return when (periodo) {
            PeriodoFiltro.Hoy -> {
                val desde = hoy.atStartOfDay(ZONA_LIMA).toInstant().toEpochMilli()
                val hasta = hoy.plusDays(1).atStartOfDay(ZONA_LIMA).toInstant().toEpochMilli() - 1L
                RangoTiempo(
                    desdeMs = desde,
                    hastaMs = hasta,
                    etiqueta = "Hoy (${hoy.format(FORMATTER_FECHA)})"
                )
            }
            PeriodoFiltro.Ayer -> {
                val ayer = hoy.minusDays(1)
                val desde = ayer.atStartOfDay(ZONA_LIMA).toInstant().toEpochMilli()
                val hasta = hoy.atStartOfDay(ZONA_LIMA).toInstant().toEpochMilli() - 1L
                RangoTiempo(
                    desdeMs = desde,
                    hastaMs = hasta,
                    etiqueta = "Ayer (${ayer.format(FORMATTER_FECHA)})"
                )
            }
            is PeriodoFiltro.Rango -> {
                val inicioNorm = periodo.inicio.withSecond(0).withNano(0)
                val finNorm = periodo.fin.withSecond(0).withNano(0)
                val desde = inicioNorm.atZone(ZONA_LIMA).toInstant().toEpochMilli()
                val hasta = finNorm.withSecond(59).withNano(999_000_000)
                    .atZone(ZONA_LIMA).toInstant().toEpochMilli()
                RangoTiempo(
                    desdeMs = desde,
                    hastaMs = hasta,
                    etiqueta = "${inicioNorm.format(FORMATTER_FECHA_HORA)} - ${finNorm.format(FORMATTER_FECHA_HORA)}"
                )
            }
        }
    }

    fun esRangoValido(inicio: LocalDateTime, fin: LocalDateTime): Boolean {
        val inicioNorm = inicio.withSecond(0).withNano(0)
        val finNorm = fin.withSecond(0).withNano(0)
        return !inicioNorm.isAfter(finNorm)
    }

    fun calcularResumen(pagos: List<PagoEntity>): ResumenPagos {
        var suma = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
        var sinMonto = 0
        for (pago in pagos) {
            val monto = FormateadorEventoPago.parsearMonto(pago.monto)
            if (monto == null) {
                sinMonto++
            } else {
                suma = suma.add(monto)
            }
        }
        return ResumenPagos(
            cantidad = pagos.size,
            sumaSoles = suma.setScale(2, RoundingMode.HALF_UP),
            sinMonto = sinMonto
        )
    }
}
