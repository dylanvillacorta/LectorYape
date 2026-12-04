package com.dylanvillacorta.lectoryape.data

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Calculo puro de la clave de idempotencia segun ARQUITECTURA §3.4:
 * SHA-512(device_id + "|" + key + "|" + postTime) en hexadecimal minusculas (128 caracteres).
 */
object IdempotenciaPagos {

    fun calcularClave(deviceId: String, notifKey: String, postTime: Long): String {
        val entrada = "$deviceId|$notifKey|$postTime"
        val digest = MessageDigest.getInstance("SHA-512")
            .digest(entrada.toByteArray(StandardCharsets.UTF_8))
        val hex = StringBuilder(digest.size * 2)
        for (byte in digest) {
            val valor = byte.toInt() and 0xFF
            hex.append(HEX_CHARS[valor ushr 4])
            hex.append(HEX_CHARS[valor and 0x0F])
        }
        return hex.toString()
    }

    private const val HEX_CHARS = "0123456789abcdef"
}
