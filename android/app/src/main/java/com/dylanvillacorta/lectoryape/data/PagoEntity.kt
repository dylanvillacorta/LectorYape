package com.dylanvillacorta.lectoryape.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter

/**
 * Estados validos de un pago persistido localmente en Room (ARQUITECTURA §3.5).
 */
enum class EstadoPago(val valor: String) {
    PENDIENTE(PagoEntity.ESTADO_PENDIENTE),
    PUBLICADO(PagoEntity.ESTADO_PUBLICADO);

    companion object {
        fun desdeValor(valor: String): EstadoPago {
            return entries.firstOrNull { it.valor == valor }
                ?: throw IllegalArgumentException("Estado de pago invalido en Room: $valor")
        }
    }
}

/**
 * Convertidores Room para restringir la columna `estado` a los valores validos.
 */
class LectorYapeConverters {
    @TypeConverter
    fun fromEstadoPago(estado: EstadoPago): String = estado.valor

    @TypeConverter
    fun toEstadoPago(valor: String): EstadoPago = EstadoPago.desdeValor(valor)
}

/**
 * Entidad Room que representa un pago de Yape persistido localmente (ARQUITECTURA §3.5).
 */
@Entity(
    tableName = "pagos",
    indices = [
        Index(value = ["estado", "post_time"], name = "index_pagos_estado_post_time"),
        Index(value = ["post_time"], name = "index_pagos_post_time")
    ]
)
data class PagoEntity(
    @PrimaryKey
    @ColumnInfo(name = "clave")
    val clave: String,

    @ColumnInfo(name = "notif_key")
    val notifKey: String,

    @ColumnInfo(name = "post_time")
    val postTime: Long,

    @ColumnInfo(name = "remitente")
    val remitente: String?,

    @ColumnInfo(name = "monto")
    val monto: String?,

    @ColumnInfo(name = "codigo")
    val codigo: String? = null,

    @ColumnInfo(name = "esquema", defaultValue = "'$ESQUEMA_PAQUETE_SIN_ESQUEMA'")
    val esquema: String = ESQUEMA_PAQUETE_SIN_ESQUEMA,

    @ColumnInfo(name = "texto_crudo")
    val textoCrudo: String,

    @ColumnInfo(name = "estado")
    val estado: EstadoPago,

    @ColumnInfo(name = "guardado_en")
    val guardadoEn: Long,

    @ColumnInfo(name = "publicado_en")
    val publicadoEn: Long? = null,

    @ColumnInfo(name = "seq_servidor")
    val seqServidor: Long? = null
) {
    companion object {
        const val ESTADO_PENDIENTE = "pendiente"
        const val ESTADO_PUBLICADO = "publicado"
        const val ESQUEMA_PAQUETE_SIN_ESQUEMA = "PAQUETE_SIN_ESQUEMA"
        const val DIAS_RETENCION_PUBLICADOS: Long = 10L
    }
}
