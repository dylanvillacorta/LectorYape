package com.dylanvillacorta.lectoryape.ui

import com.dylanvillacorta.lectoryape.data.ConfiguracionLocal

/**
 * Resultado de validar el campo de segundos antes de borrar la notificacion de Yape.
 */
sealed interface ResultadoValidacionRetraso {
    data class Valido(val segundos: Int) : ResultadoValidacionRetraso
    data class Invalido(val mensajeError: String) : ResultadoValidacionRetraso
}

/**
 * Valida la entrada de retraso de cancelacion en la capa ui usando los limites de [ConfiguracionLocal].
 */
object ValidadorRetrasoCancelacion {

    private val ENTERO_REGEX = Regex("^-?\\d+$")

    fun validar(textoCrudo: String?): ResultadoValidacionRetraso {
        val limpio = textoCrudo?.trim().orEmpty()
        if (limpio.isEmpty()) {
            return ResultadoValidacionRetraso.Invalido(
                "Ingresa un número entero entre ${ConfiguracionLocal.RETRASO_CANCELACION_MIN_SEGUNDOS} y ${ConfiguracionLocal.RETRASO_CANCELACION_MAX_SEGUNDOS} segundos."
            )
        }
        if (!ENTERO_REGEX.matches(limpio)) {
            return ResultadoValidacionRetraso.Invalido(
                "Ingresa un número entero válido."
            )
        }
        val valor = limpio.toIntOrNull()
        if (valor == null ||
            valor !in ConfiguracionLocal.RETRASO_CANCELACION_MIN_SEGUNDOS..ConfiguracionLocal.RETRASO_CANCELACION_MAX_SEGUNDOS
        ) {
            return ResultadoValidacionRetraso.Invalido(
                "El retraso debe estar entre ${ConfiguracionLocal.RETRASO_CANCELACION_MIN_SEGUNDOS} y ${ConfiguracionLocal.RETRASO_CANCELACION_MAX_SEGUNDOS} segundos."
            )
        }
        return ResultadoValidacionRetraso.Valido(valor)
    }
}
