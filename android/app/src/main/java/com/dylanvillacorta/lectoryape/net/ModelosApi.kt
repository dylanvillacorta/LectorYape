package com.dylanvillacorta.lectoryape.net

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Cuerpo de peticion para POST /v1/pagos segun contracts/openapi/openapi.yaml.
 */
@Serializable
data class PagoNuevo(
    @SerialName("clave")
    val clave: String,
    @SerialName("device_id")
    val deviceId: String,
    @SerialName("notif_key")
    val notifKey: String,
    @SerialName("post_time")
    val postTime: Long,
    @SerialName("pagado_en")
    val pagadoEn: String,
    @SerialName("remitente")
    val remitente: String? = null,
    @SerialName("monto")
    val monto: String? = null,
    @SerialName("codigo")
    val codigo: String? = null,
    @SerialName("esquema")
    val esquema: String,
    @SerialName("texto_crudo")
    val textoCrudo: String
)

/**
 * Respuesta de POST /v1/pagos (201 nuevo o 200 duplicado).
 */
@Serializable
data class ResultadoPago(
    @SerialName("seq")
    val seq: Long,
    @SerialName("duplicado")
    val duplicado: Boolean
)

/**
 * Cuerpo de peticion para POST /v1/latidos.
 */
@Serializable
data class Latido(
    @SerialName("device_id")
    val deviceId: String,
    @SerialName("version_app")
    val versionApp: String,
    @SerialName("pendientes")
    val pendientes: Int,
    @SerialName("permiso_notificaciones")
    val permisoNotificaciones: Boolean
)

/**
 * Respuesta de GET /health (200).
 */
@Serializable
data class Salud(
    @SerialName("status")
    val status: String
)

/**
 * Respuesta de error uniforme RFC 7807 (application/problem+json).
 */
@Serializable
data class Problema(
    @SerialName("type")
    val type: String? = null,
    @SerialName("title")
    val title: String? = null,
    @SerialName("status")
    val status: Int? = null,
    @SerialName("detail")
    val detail: String? = null
)

/**
 * Convierte timestamps en milisegundos a formato ISO 8601 con zona America/Lima.
 */
object FormateadorFechaIso {
    private val ZONA_LIMA: ZoneId = ZoneId.of("America/Lima")

    fun aIso8601Lima(postTimeMs: Long): String {
        return Instant.ofEpochMilli(postTimeMs)
            .atZone(ZONA_LIMA)
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
    }
}
