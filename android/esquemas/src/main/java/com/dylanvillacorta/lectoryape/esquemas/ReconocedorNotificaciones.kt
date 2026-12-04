package com.dylanvillacorta.lectoryape.esquemas

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Clasificacion del resultado de evaluar una notificacion contra el catalogo de esquemas.
 */
enum class CategoriaReconocimiento {
    RECONOCIDA,
    PAQUETE_SIN_ESQUEMA,
    NO_ES_PAGO,
    RESUMEN_DE_GRUPO,
    VACIA,
    OTRO_PAQUETE
}

/**
 * Resultado de reconocer una notificacion usando el catalogo de esquemas validados.
 */
data class Reconocimiento(
    val categoria: CategoriaReconocimiento,
    val esquemaId: String? = null,
    val remitente: String? = null,
    val monto: String? = null,
    val codigoSeguridad: String? = null,
    val textoCrudo: String
)

/**
 * Reconocedor de notificaciones basado en el catalogo ordenado de [EsquemaNotificacion].
 */
class ReconocedorNotificaciones(
    private val esquemas: List<EsquemaNotificacion> = CatalogoEsquemas.ESQUEMAS,
    private val paqueteYape: String = CatalogoEsquemas.PAQUETE_YAPE
) {

    fun reconocer(
        paquete: String?,
        titulo: CharSequence?,
        texto: CharSequence?,
        textoLargo: CharSequence?,
        esResumenDeGrupo: Boolean = false
    ): Reconocimiento {
        val tituloLimpio = safeTrimmed(titulo)
        val textoLimpio = safeTrimmed(texto)
        val textoLargoLimpio = safeTrimmed(textoLargo)
        val textoCrudo = construirTextoCrudo(tituloLimpio, textoLimpio, textoLargoLimpio)

        if (paquete.isNullOrBlank() || paquete != paqueteYape) {
            return Reconocimiento(
                categoria = CategoriaReconocimiento.OTRO_PAQUETE,
                textoCrudo = textoCrudo
            )
        }

        if (esResumenDeGrupo) {
            return Reconocimiento(
                categoria = CategoriaReconocimiento.RESUMEN_DE_GRUPO,
                textoCrudo = textoCrudo
            )
        }

        if (tituloLimpio == null && textoLimpio == null && textoLargoLimpio == null) {
            return Reconocimiento(
                categoria = CategoriaReconocimiento.VACIA,
                textoCrudo = ""
            )
        }

        val tituloNormalizado = tituloLimpio?.let(::normalizarEspacios)

        for (esquema in esquemas) {
            if (esquema.paquete != paquete) continue
            if (esquema.patronTitulo != null && tituloNormalizado != null) {
                if (!esquema.patronTitulo.containsMatchIn(tituloNormalizado)) {
                    continue
                }
            }

            val candidatos = buildList {
                if (textoLargoLimpio != null) {
                    add(Candidato(textoLargoLimpio, esBigText = true))
                }
                if (textoLimpio != null && textoLimpio != textoLargoLimpio) {
                    add(Candidato(textoLimpio, esBigText = false))
                }
                if (esquema.patronTitulo == null && tituloLimpio != null &&
                    tituloLimpio != textoLargoLimpio && tituloLimpio != textoLimpio
                ) {
                    add(Candidato(tituloLimpio, esBigText = false))
                }
            }

            var mejorCoincidencia: Coincidencia? = null
            for (candidato in candidatos) {
                val normalizado = normalizarEspacios(candidato.texto)
                val match = esquema.patronTexto.find(normalizado) ?: continue
                val remitenteBruto = runCatching { match.groups["remitente"]?.value }.getOrNull() ?: continue
                val montoBruto = runCatching { match.groups["monto"]?.value }.getOrNull() ?: continue

                val remitenteLimpio = limpiarRemitente(remitenteBruto, esquema, tituloNormalizado) ?: continue
                val montoNormalizado = normalizarMonto(montoBruto) ?: continue
                val codigoSeguridad = runCatching {
                    match.groups["codigo"]?.value?.trim()?.takeIf { it.isNotEmpty() }
                }.getOrNull()

                val actual = Coincidencia(
                    reconocimiento = Reconocimiento(
                        categoria = CategoriaReconocimiento.RECONOCIDA,
                        esquemaId = esquema.id,
                        remitente = remitenteLimpio,
                        monto = montoNormalizado,
                        codigoSeguridad = codigoSeguridad,
                        textoCrudo = textoCrudo
                    ),
                    longitudNormalizada = normalizado.length,
                    esBigText = candidato.esBigText
                )

                if (mejorCoincidencia == null || esMasCompleta(actual, mejorCoincidencia)) {
                    mejorCoincidencia = actual
                }
            }

            if (mejorCoincidencia != null) {
                return mejorCoincidencia.reconocimiento
            }
        }

        val tituloEsDePago = tituloNormalizado == null ||
            esquemas.any { it.patronTitulo == null } ||
            esquemas.any { it.patronTitulo?.containsMatchIn(tituloNormalizado) == true }

        val categoriaNoReconocida = if (tituloEsDePago) {
            CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA
        } else {
            CategoriaReconocimiento.NO_ES_PAGO
        }

        return Reconocimiento(
            categoria = categoriaNoReconocida,
            textoCrudo = textoCrudo
        )
    }

    private data class Candidato(
        val texto: String,
        val esBigText: Boolean
    )

    private data class Coincidencia(
        val reconocimiento: Reconocimiento,
        val longitudNormalizada: Int,
        val esBigText: Boolean
    )

    private fun esMasCompleta(nueva: Coincidencia, actual: Coincidencia): Boolean {
        val nuevaTieneCodigo = nueva.reconocimiento.codigoSeguridad != null
        val actualTieneCodigo = actual.reconocimiento.codigoSeguridad != null
        if (nuevaTieneCodigo != actualTieneCodigo) {
            return nuevaTieneCodigo
        }
        if (nueva.longitudNormalizada != actual.longitudNormalizada) {
            return nueva.longitudNormalizada > actual.longitudNormalizada
        }
        return nueva.esBigText && !actual.esBigText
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

    private fun normalizarEspacios(entrada: String): String {
        return entrada
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace('\u00A0', ' ')
            .replace(ESPACIOS_MULTIPLES, " ")
            .trim()
    }

    private fun limpiarRemitente(
        bruto: String,
        esquema: EsquemaNotificacion,
        tituloNormalizado: String?
    ): String? {
        var limpio = bruto.trim()
        limpio = limpio.replace(PREFIJO_YAPE, "").trim()
        limpio = limpio.replace(ESPACIOS_MULTIPLES, " ").trim()
        if (limpio.isEmpty()) return null
        if (TITULOS_RESERVADOS.any { it.equals(limpio, ignoreCase = true) }) {
            return null
        }
        if (esquema.patronTitulo?.containsMatchIn(limpio) == true) {
            return null
        }
        if (esquema.patronTitulo != null && tituloNormalizado != null && limpio.equals(tituloNormalizado, ignoreCase = true)) {
            return null
        }
        return limpio
    }

    private fun normalizarMonto(bruto: String): String? {
        val sinComas = bruto.replace(",", "").trim()
        if (sinComas.isEmpty() || sinComas.length > MAX_DIGITOS_MONTO) return null
        val decimal = sinComas.toBigDecimalOrNull() ?: return null
        if (decimal <= BigDecimal.ZERO || decimal > MAX_MONTO) return null
        return try {
            decimal.setScale(2, RoundingMode.UNNECESSARY).toPlainString()
        } catch (_: ArithmeticException) {
            null
        }
    }

    companion object {
        private const val MAX_DIGITOS_MONTO = 15
        private val MAX_MONTO = BigDecimal("9999999999.99")
        private val ESPACIOS_MULTIPLES = Regex("\\s+")
        private val PREFIJO_YAPE = Regex("^(?:¡?Yape!?)\\s+", RegexOption.IGNORE_CASE)
        private val TITULOS_RESERVADOS = setOf("Confirmación de Pago", "Confirmacion de Pago")

        private val POR_DEFECTO = ReconocedorNotificaciones()

        fun reconocer(
            paquete: String?,
            titulo: CharSequence?,
            texto: CharSequence?,
            textoLargo: CharSequence?,
            esResumenDeGrupo: Boolean = false
        ): Reconocimiento {
            return POR_DEFECTO.reconocer(
                paquete = paquete,
                titulo = titulo,
                texto = texto,
                textoLargo = textoLargo,
                esResumenDeGrupo = esResumenDeGrupo
            )
        }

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
