package com.dylanvillacorta.lectoryape.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParserPagoYapeTest {

    private val parser = ParserPagoYape()

    @Test
    fun parseaFormatoRealDeYapeValidadoEnEtapa1() {
        val ejemplos = listOf(
            Triple("Marta Rio* te envió un pago por S/ 0.1. El cód. de seguridad es: 264", "Marta Rio*", "0.10"),
            Triple("Jorge Salc* te envió un pago por S/ 0.24. El cód. de seguridad es: 517", "Jorge Salc*", "0.24"),
            Triple("Elena Ñaup* te envió un pago por S/ 1.5. El cód. de seguridad es: 206", "Elena Ñaup*", "1.50"),
            Triple("Hugo Álv* te envió un pago por S/ 1. El cód. de seguridad es: 353", "Hugo Álv*", "1.00"),
            Triple("Diego Ram* te envió un pago por S/ 10.5. El cód. de seguridad es: 356", "Diego Ram*", "10.50")
        )

        for ((texto, remitenteEsperado, montoEsperado) in ejemplos) {
            val res = parser.parsear(
                title = "Confirmación de Pago",
                text = texto,
                bigText = texto
            )
            assertEquals("Remitente para: $texto", remitenteEsperado, res.remitente)
            assertEquals("Monto para: $texto", montoEsperado, res.monto)
            assertEquals("Confirmación de Pago\n$texto", res.textoCrudo)
        }

        val mayusculaAcentuada = parser.parsear(
            title = "Confirmación de Pago",
            text = "ÁNGEL ÑAUP* te envió un pago por S/ 1,250.5. El cód. de seguridad es: 999",
            bigText = "ÁNGEL ÑAUP* te envió un pago por S/ 1,250.5. El cód. de seguridad es: 999"
        )
        assertEquals("ÁNGEL ÑAUP*", mayusculaAcentuada.remitente)
        assertEquals("1250.50", mayusculaAcentuada.monto)

        val sinCodigoSeguridad = parser.parsear(
            title = "Confirmación de Pago",
            text = "Marta Rio* te envió un pago por S/ 15.",
            bigText = "Marta Rio* te envió un pago por S/ 15."
        )
        assertEquals("Marta Rio*", sinCodigoSeguridad.remitente)
        assertEquals("15.00", sinCodigoSeguridad.monto)
        assertEquals("Confirmación de Pago\nMarta Rio* te envió un pago por S/ 15.", sinCodigoSeguridad.textoCrudo)

        val soloTituloConfirmacion = parser.parsear(
            title = "Confirmación de Pago",
            text = "Contenido no reconocido",
            bigText = null
        )
        assertNull(soloTituloConfirmacion.remitente)
        assertNull(soloTituloConfirmacion.monto)
        assertEquals("Confirmación de Pago\nContenido no reconocido", soloTituloConfirmacion.textoCrudo)

        val tresDecimalesFormatoReal = parser.parsear(
            title = "Confirmación de Pago",
            text = "Marta Rio* te envió un pago por S/ 10.123. El cód. de seguridad es: 264",
            bigText = null
        )
        assertNull(tresDecimalesFormatoReal.remitente)
        assertNull(tresDecimalesFormatoReal.monto)

        val montoCeroFormatoReal = parser.parsear(
            title = "Confirmación de Pago",
            text = "Marta Rio* te envió un pago por S/ 0. El cód. de seguridad es: 264",
            bigText = null
        )
        assertNull(montoCeroFormatoReal.remitente)
        assertNull(montoCeroFormatoReal.monto)
    }

    @Test
    fun parseaVariantesPrincipalesDeYape() {
        val caso1 = parser.parsear(
            title = "Yape!",
            text = "Nombre Apellido te envió un pago por S/ 25.00",
            bigText = null
        )
        assertEquals("Nombre Apellido", caso1.remitente)
        assertEquals("25.00", caso1.monto)

        val caso2 = parser.parsear(
            title = "Yape!",
            text = "Yape! Nombre te envió S/ 1.50",
            bigText = null
        )
        assertEquals("Nombre", caso2.remitente)
        assertEquals("1.50", caso2.monto)

        val caso3 = parser.parsear(
            title = "Yape!",
            text = "Recibiste un yapeo de Luis Gómez por S/ 45.50",
            bigText = null
        )
        assertEquals("Luis Gómez", caso3.remitente)
        assertEquals("45.50", caso3.monto)
    }

    @Test
    fun normalizaMontosConMilesSinDecimalesYUnDecimal() {
        val miles = parser.parsear(
            title = "Yape!",
            text = "Ana Torres te envió un pago por S/ 1,250.00",
            bigText = null
        )
        assertEquals("Ana Torres", miles.remitente)
        assertEquals("1250.00", miles.monto)

        val unDecimal = parser.parsear(
            title = "Yape!",
            text = "Carlos Ruiz te envió S/ 25.5",
            bigText = null
        )
        assertEquals("Carlos Ruiz", unDecimal.remitente)
        assertEquals("25.50", unDecimal.monto)

        val sinDecimales = parser.parsear(
            title = "Yape!",
            text = "Carlos Ruiz te envio S/ 25",
            bigText = null
        )
        assertEquals("Carlos Ruiz", sinDecimales.remitente)
        assertEquals("25.00", sinDecimales.monto)

        val conPuntoYSinEspacio = parser.parsear(
            title = "Yape!",
            text = "Yape! Rosa Díaz te envió S/.100.00!",
            bigText = null
        )
        assertEquals("Rosa Díaz", conPuntoYSinEspacio.remitente)
        assertEquals("100.00", conPuntoYSinEspacio.monto)

        val sinPuntoNiEspacio = parser.parsear(
            title = "Yape!",
            text = "Luis Peña te envió S/25.00",
            bigText = null
        )
        assertEquals("Luis Peña", sinPuntoNiEspacio.remitente)
        assertEquals("25.00", sinPuntoNiEspacio.monto)

        val puntoFinal = parser.parsear(
            title = "Yape!",
            text = "Rosa Díaz te envió un pago por S/ 25.00.",
            bigText = null
        )
        assertEquals("Rosa Díaz", puntoFinal.remitente)
        assertEquals("25.00", puntoFinal.monto)

        val negocioConDigitos = parser.parsear(
            title = "Yape!",
            text = "Bodega 24H te envió un yapeo por S/ 40.5",
            bigText = null
        )
        assertEquals("Bodega 24H", negocioConDigitos.remitente)
        assertEquals("40.50", negocioConDigitos.monto)
    }

    @Test
    fun soportaTildesEnesYPrefiereBigText() {
        val conTildes = parser.parsear(
            title = "Yape!",
            text = "María Núñez...",
            bigText = "María Núñez te envió un pago por S/ 88.50"
        )
        assertEquals("María Núñez", conTildes.remitente)
        assertEquals("88.50", conTildes.monto)
        assertEquals(
            "Yape!\nMaría Núñez...\nMaría Núñez te envió un pago por S/ 88.50",
            conTildes.textoCrudo
        )

        val soloBigText = parser.parsear(
            title = "Yape!",
            text = null,
            bigText = "Ana Torres te envió S/ 1,250.5"
        )
        assertEquals("Ana Torres", soloBigText.remitente)
        assertEquals("1250.50", soloBigText.monto)
        assertEquals(
            "Yape!\nAna Torres te envió S/ 1,250.5",
            soloBigText.textoCrudo
        )

        val conEne = parser.parsear(
            title = "Óscar Ñañez te envió S/ 12.00",
            text = null,
            bigText = null
        )
        assertEquals("Óscar Ñañez", conEne.remitente)
        assertEquals("12.00", conEne.monto)
    }

    @Test
    fun noReconoceTextosSinSolesOMontosInvalidosPeroPreservaTextoCrudo() {
        val censurada = parser.parsear(
            title = "Yape!",
            text = "Contenido oculto",
            bigText = null
        )
        assertNull(censurada.remitente)
        assertNull(censurada.monto)
        assertEquals("Yape!\nContenido oculto", censurada.textoCrudo)

        val sinSoles = parser.parsear(
            title = "Yape!",
            text = "Juan Perez te envió 25.00",
            bigText = null
        )
        assertNull(sinSoles.remitente)
        assertNull(sinSoles.monto)
        assertEquals("Yape!\nJuan Perez te envió 25.00", sinSoles.textoCrudo)

        val otraMoneda = parser.parsear(
            title = "Yape!",
            text = "Juan Perez te envió USD 25.00",
            bigText = null
        )
        assertNull(otraMoneda.remitente)
        assertNull(otraMoneda.monto)

        val montoCero = parser.parsear(
            title = "Yape!",
            text = "Juan Perez te envió S/ 0.00",
            bigText = null
        )
        assertNull(montoCero.remitente)
        assertNull(montoCero.monto)

        val tresDecimales = parser.parsear(
            title = "Yape!",
            text = "Juan Perez te envió S/ 25.123",
            bigText = null
        )
        assertNull(tresDecimales.remitente)
        assertNull(tresDecimales.monto)

        val promo = parser.parsear(
            title = "Yape!",
            text = "Aprovecha 50% de descuento hoy",
            bigText = null
        )
        assertNull(promo.remitente)
        assertNull(promo.monto)
        assertEquals("Yape!\nAprovecha 50% de descuento hoy", promo.textoCrudo)

        val vacio = parser.parsear(title = null, text = "   ", bigText = null)
        assertNull(vacio.remitente)
        assertNull(vacio.monto)
        assertEquals("", vacio.textoCrudo)
    }

    @Test
    fun toleraEntradasMuyLargasYCharSequenceDefectuosoSinTruncarTextoCrudo() {
        val textoLargo = "Detalle extenso " + "A".repeat(12_000)
        val muyLargo = parser.parsear(
            title = "Yape!",
            text = "Resumen corto",
            bigText = textoLargo
        )
        assertNull(muyLargo.remitente)
        assertNull(muyLargo.monto)
        assertEquals("Yape!\nResumen corto\n$textoLargo", muyLargo.textoCrudo)

        val charSequenceRoto = object : CharSequence {
            override val length: Int = 4
            override fun get(index: Int): Char = 'a'
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = "aaaa"
            override fun toString(): String = throw IllegalStateException("toString roto")
        }
        val conError = parser.parsear(
            title = charSequenceRoto,
            text = "Juan Pérez te envió S/ 10.00",
            bigText = null
        )
        assertEquals("Juan Pérez", conError.remitente)
        assertEquals("10.00", conError.monto)
        assertEquals("Juan Pérez te envió S/ 10.00", conError.textoCrudo)
    }

    @Test
    fun soportaPatronesConfigurables() {
        val customParser = ParserPagoYape(
            patrones = listOf(
                Regex("^Pago de (?<remitente>.+?) monto S/ (?<monto>\\d+(?:\\.\\d{1,2})?)$")
            )
        )
        val res = customParser.parsear(
            title = null,
            text = "Pago de José Peña monto S/ 19.9",
            bigText = null
        )
        assertEquals("José Peña", res.remitente)
        assertEquals("19.90", res.monto)
    }
}
