package com.dylanvillacorta.lectoryape.net

/**
 * Resultado tipado al enviar un pago mediante POST /v1/pagos.
 */
sealed interface ResultadoEnvioPago {
    data class Exito(
        val seq: Long,
        val duplicado: Boolean
    ) : ResultadoEnvioPago

    data class ErrorTransitorio(
        val motivo: String,
        val codigoHttp: Int? = null
    ) : ResultadoEnvioPago

    data class ErrorPermanente(
        val codigoHttp: Int,
        val detail: String,
        val title: String? = null
    ) : ResultadoEnvioPago
}

/**
 * Resultado tipado al consultar GET /health.
 */
sealed interface ResultadoSalud {
    data object Ok : ResultadoSalud

    data class ErrorTransitorio(
        val motivo: String,
        val codigoHttp: Int? = null
    ) : ResultadoSalud

    data class ErrorPermanente(
        val codigoHttp: Int,
        val detail: String
    ) : ResultadoSalud
}

/**
 * Resultado tipado al enviar un latido mediante POST /v1/latidos.
 */
sealed interface ResultadoLatido {
    data object Ok : ResultadoLatido

    data class ErrorTransitorio(
        val motivo: String,
        val codigoHttp: Int? = null
    ) : ResultadoLatido

    data class ErrorPermanente(
        val codigoHttp: Int,
        val detail: String
    ) : ResultadoLatido
}
