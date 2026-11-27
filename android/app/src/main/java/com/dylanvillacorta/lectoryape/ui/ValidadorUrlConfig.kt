package com.dylanvillacorta.lectoryape.ui

import java.net.URI
import java.net.URISyntaxException

/**
 * Resultado de validar la URL del servidor ingresada en la interfaz.
 */
sealed interface ResultadoValidacionUrl {
    data class Valida(val urlNormalizada: String) : ResultadoValidacionUrl
    data class Invalida(val mensajeError: String) : ResultadoValidacionUrl
}

/**
 * Valida la URL del servidor en la capa ui sin depender de net.
 * En release exige https://; en debug acepta http:// solo para 10.0.2.2 o localhost.
 */
object ValidadorUrlConfig {

    private val HOSTS_HTTP_DEBUG = setOf("10.0.2.2", "localhost")

    fun validar(urlCruda: String?, permitirHttpDebug: Boolean): ResultadoValidacionUrl {
        val limpia = urlCruda?.trim()?.trimEnd('/') ?: ""
        if (limpia.isEmpty()) {
            return ResultadoValidacionUrl.Invalida("Ingresa la URL del servidor.")
        }

        val uri = try {
            URI(limpia)
        } catch (_: URISyntaxException) {
            return ResultadoValidacionUrl.Invalida("La URL no tiene un formato válido.")
        }

        val esquema = uri.scheme?.lowercase() ?: ""
        when (esquema) {
            "https" -> Unit
            "http" -> {
                if (!permitirHttpDebug) {
                    return ResultadoValidacionUrl.Invalida(
                        "En producción la URL debe empezar por https://."
                    )
                }
                val host = uri.host?.lowercase() ?: ""
                if (host !in HOSTS_HTTP_DEBUG) {
                    return ResultadoValidacionUrl.Invalida(
                        "En debug solo se permite http:// para 10.0.2.2 o localhost."
                    )
                }
            }
            else -> {
                return ResultadoValidacionUrl.Invalida(
                    if (permitirHttpDebug) {
                        "La URL debe empezar por https:// (o http:// para 10.0.2.2)."
                    } else {
                        "La URL debe empezar por https://."
                    }
                )
            }
        }

        val host = uri.host
        if (host.isNullOrBlank()) {
            return ResultadoValidacionUrl.Invalida("La URL debe incluir un servidor válido.")
        }
        if (uri.port != -1 && uri.port !in 1..65535) {
            return ResultadoValidacionUrl.Invalida("El puerto de la URL no es válido.")
        }
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) {
            return ResultadoValidacionUrl.Invalida(
                "La URL base no debe incluir usuario, parámetros ni fragmentos."
            )
        }

        return ResultadoValidacionUrl.Valida(limpia)
    }
}
