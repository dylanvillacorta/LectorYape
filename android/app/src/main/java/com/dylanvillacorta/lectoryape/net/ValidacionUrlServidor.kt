package com.dylanvillacorta.lectoryape.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Valida y normaliza la URL base del servidor segun el modo de compilacion.
 * En release solo se permite https; en debug tambien http para desarrollo local.
 */
object ValidacionUrlServidor {

    private val HOSTS_HTTP_DEBUG = setOf("10.0.2.2", "localhost")

    fun validarYNormalizar(urlCruda: String?, permitirHttp: Boolean): HttpUrl? {
        val limpia = urlCruda?.trim()?.trimEnd('/') ?: return null
        if (limpia.isBlank()) return null

        val parsed = limpia.toHttpUrlOrNull() ?: return null
        val esquemaValido = when (parsed.scheme.lowercase()) {
            "https" -> true
            "http" -> permitirHttp && parsed.host.lowercase() in HOSTS_HTTP_DEBUG
            else -> false
        }
        if (!esquemaValido || parsed.host.isBlank()) {
            return null
        }
        if (
            parsed.encodedQuery != null ||
            parsed.encodedFragment != null ||
            parsed.username.isNotEmpty() ||
            parsed.password.isNotEmpty()
        ) {
            return null
        }
        return parsed
    }
}
