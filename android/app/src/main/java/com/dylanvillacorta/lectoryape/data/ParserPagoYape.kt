package com.dylanvillacorta.lectoryape.data

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Resultado de extraer remitente, monto normalizado a 2 decimales y texto crudo
 * desde los campos de una notificacion de Yape.
 */
data class PagoParseado(
    val remitente: String?,
    val monto: String?,
    val textoCrudo: String
)

/**
 * Parser configurable para extraer remitente y monto desde notificaciones de Yape.
 * Soporta variantes con tildes, enes, prefijo Yape!, separador de miles y 0 a 2 decimales.
 * Si no reconoce un pago valido con S/, devuelve remitente y monto nulos preservando textoCrudo.
 */
class ParserPagoYape(
    private val patrones: List<Regex> = PATRONES_POR_DEFECTO
) {

    fun parsear(
        title: CharSequence?,
        text: CharSequence?,
        bigText: CharSequence?
    ): PagoParseado {
        val titulo = safeTrimmed(title)
        val texto = safeTrimmed(text)
        val textoLargo = safeTrimmed(bigText)

        val textoCrudo = construirTextoCrudo(titulo, texto, textoLargo)
        val candidatos = listOfNotNull(textoLargo, texto, titulo, textoCrudo.takeIf { it.isNotBlank() }).distinct()

        for (candidato in candidatos) {
            val resultado = intentarParsearTexto(candidato)
            if (resultado != null) {
                return PagoParseado(
                    remitente = resultado.first,
                    monto = resultado.second,
                    textoCrudo = textoCrudo
                )
            }
        }

        return PagoParseado(
            remitente = null,
            monto = null,
            textoCrudo = textoCrudo
        )
    }

    private fun safeTrimmed(value: CharSequence?): String? {
        if (value == null) return null
        val raw = try {
            value.toString()
        } catch (_: Exception) {
            return null
        }
        return raw.trim().takeIf { it.isNotEmpty() }
    }

    private fun intentarParsearTexto(entrada: String): Pair<String, String>? {
        val normalizado = entrada.replace('\n', ' ').replace(ESPACIOS_MULTIPLES, " ").trim()
        for (patron in patrones) {
            val match = patron.find(normalizado) ?: continue
            val remitenteBruto = match.groups["remitente"]?.value ?: continue
            val montoBruto = match.groups["monto"]?.value ?: continue

            val remitenteLimpio = limpiarRemitente(remitenteBruto) ?: continue
            val montoNormalizado = normalizarMonto(montoBruto) ?: continue
            return remitenteLimpio to montoNormalizado
        }
        return null
    }

    private fun limpiarRemitente(bruto: String): String? {
        var limpio = bruto.trim()
        limpio = limpio.replace(PREFIJO_YAPE, "").trim()
        limpio = limpio.replace(ESPACIOS_MULTIPLES, " ").trim()
        return limpio.takeIf { it.isNotEmpty() }
    }

    private fun normalizarMonto(bruto: String): String? {
        val sinComas = bruto.replace(",", "").trim()
        if (sinComas.isEmpty() || sinComas.length > MAX_DIGITOS_MONTO) return null
        val decimal = sinComas.toBigDecimalOrNull() ?: return null
        if (decimal <= BigDecimal.ZERO) return null
        return try {
            decimal.setScale(2, RoundingMode.UNNECESSARY).toPlainString()
        } catch (_: ArithmeticException) {
            null
        }
    }

    companion object {
        private const val MAX_DIGITOS_MONTO = 32
        private val ESPACIOS_MULTIPLES = Regex("\\s+")
        private val PREFIJO_YAPE = Regex("^(?:¡?Yape!?)\\s+", RegexOption.IGNORE_CASE)

        private const val GRUPO_REMITENTE = "(?<remitente>[\\p{L}][\\p{L}\\p{M}\\p{N} .,'&*-]{0,80}?)"
        private const val GRUPO_MONTO = "(?<monto>(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)(?!\\.\\d)(?![\\d,])"
        private const val MONEDA_SOLES = "[Ss]/\\.?\\s*"

        val PATRONES_POR_DEFECTO: List<Regex> = listOf(
            Regex(
                "^(?:¡?Yape!?\\s+)?$GRUPO_REMITENTE\\s+te\\s+envi[oó]\\s+un\\s+pago\\s+por\\s+$MONEDA_SOLES$GRUPO_MONTO(?:\\s*[.!])?(?:\\s+El\\s+c[oó]d\\.?\\s+de\\s+seguridad\\s+es:\\s*\\d+(?:\\s*[.!])?)?$",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                "^(?:¡?Yape!?\\s+)?$GRUPO_REMITENTE\\s+te\\s+(?:envi[oó]|yape[oó])\\s+(?:un\\s+(?:pago|yapeo)\\s+por\\s+)?$MONEDA_SOLES$GRUPO_MONTO(?:\\s*[.!])?$",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                "^(?:¡?Yape!?\\s+)?Recibiste\\s+(?:un\\s+(?:yapeo|pago)\\s+de\\s+)$GRUPO_REMITENTE\\s+por\\s+$MONEDA_SOLES$GRUPO_MONTO(?:\\s*[.!])?$",
                RegexOption.IGNORE_CASE
            )
        )

        fun construirTextoCrudo(
            titulo: String?,
            texto: String?,
            textoLargo: String?
        ): String {
            val partes = linkedSetOf<String>()
            if (!titulo.isNullOrBlank()) partes.add(titulo)
            if (!texto.isNullOrBlank()) partes.add(texto)
            if (!textoLargo.isNullOrBlank()) partes.add(textoLargo)
            return partes.joinToString(separator = "\n")
        }
    }
}
