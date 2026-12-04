package com.dylanvillacorta.lectoryape.esquemas

/**
 * Catalogo ordenado de esquemas de notificacion validados en equipo real.
 * Un esquema nunca se edita en sitio si cambia el formato: se agrega una version nueva.
 */
object CatalogoEsquemas {

    const val PAQUETE_YAPE = "com.bcp.innovacxion.yapeapp"

    private const val GRUPO_REMITENTE = "(?<remitente>[\\p{L}][\\p{L}\\p{M}\\p{N} .,'\\u2019&*-]{0,80}?)"
    private const val GRUPO_MONTO = "(?<monto>(?:\\d{1,3}(?:,\\d{3})+|\\d{1,15})(?:\\.\\d{1,2})?)(?!\\.\\d)(?![\\d,])"
    private const val MONEDA_SOLES = "[Ss]/\\.?\\s*"
    private const val GRUPO_CODIGO = "(?<codigo>\\d{3})(?!\\d)"

    val YAPE_PAGO_CON_CODIGO_V1 = EsquemaNotificacion(
        id = "YAPE_PAGO_CON_CODIGO_V1",
        descripcion = "Confirmacion de pago Yape con codigo de seguridad",
        paquete = PAQUETE_YAPE,
        patronTitulo = Regex("^Confirmaci[oó]n de Pago$", RegexOption.IGNORE_CASE),
        patronTexto = Regex(
            "^$GRUPO_REMITENTE\\s+te\\s+envi[oó]\\s+un\\s+pago\\s+por\\s+$MONEDA_SOLES$GRUPO_MONTO(?:\\s*[.!])?" +
                "(?:\\s+El\\s+c[oó]d\\.?\\s+de\\s+seguridad\\s+es:\\s*$GRUPO_CODIGO(?:\\s*[.!])?)?$",
            RegexOption.IGNORE_CASE
        ),
        validadoEl = "2026-11-30"
    )

    val YAPE_PAGO_OTRA_BILLETERA_V1 = EsquemaNotificacion(
        id = "YAPE_PAGO_OTRA_BILLETERA_V1",
        descripcion = "Confirmacion de pago Yape recibido desde otra billetera interoperable (34 muestras reales)",
        paquete = PAQUETE_YAPE,
        patronTitulo = Regex("^Confirmaci[oó]n de Pago$", RegexOption.IGNORE_CASE),
        patronTexto = Regex(
            "^Yape!\\s+$GRUPO_REMITENTE\\s+te\\s+envi[oó]\\s+un\\s+pago\\s+por\\s+$MONEDA_SOLES$GRUPO_MONTO$",
            RegexOption.IGNORE_CASE
        ),
        validadoEl = "2026-12-03"
    )

    val ESQUEMAS: List<EsquemaNotificacion> = listOf(
        YAPE_PAGO_CON_CODIGO_V1,
        YAPE_PAGO_OTRA_BILLETERA_V1
    )
}
