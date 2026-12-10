package com.dylanvillacorta.lectoryape.esquemas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconocedorNotificacionesTest {

    @Test
    fun catalogoContienePaqueteYapeYEsquemaValidado() {
        assertEquals("com.bcp.innovacxion.yapeapp", CatalogoEsquemas.PAQUETE_YAPE)
        assertEquals(2, CatalogoEsquemas.ESQUEMAS.size)
        val esquemaConCodigo = CatalogoEsquemas.ESQUEMAS[0]
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", esquemaConCodigo.id)
        assertEquals(CatalogoEsquemas.PAQUETE_YAPE, esquemaConCodigo.paquete)
        assertEquals("2026-11-30", esquemaConCodigo.validadoEl)

        val esquemaOtraBilletera = CatalogoEsquemas.ESQUEMAS[1]
        assertEquals("YAPE_PAGO_OTRA_BILLETERA_V1", esquemaOtraBilletera.id)
        assertEquals(CatalogoEsquemas.PAQUETE_YAPE, esquemaOtraBilletera.paquete)
        assertEquals("2026-12-03", esquemaOtraBilletera.validadoEl)
    }

    @Test
    fun reconoceFormatoRealDeYapeValidadoEnEtapa1ConCodigo() {
        data class CasoReal(
            val texto: String,
            val remitente: String,
            val monto: String,
            val codigo: String
        )

        val ejemplos = listOf(
            CasoReal("Marta Rio* te envió un pago por S/ 0.1. El cód. de seguridad es: 264", "Marta Rio*", "0.10", "264"),
            CasoReal("Jorge Salc* te envió un pago por S/ 0.24. El cód. de seguridad es: 517", "Jorge Salc*", "0.24", "517"),
            CasoReal("Elena Ñaup* te envió un pago por S/ 1.5. El cód. de seguridad es: 206", "Elena Ñaup*", "1.50", "206"),
            CasoReal("Hugo Álv* te envió un pago por S/ 1. El cód. de seguridad es: 353", "Hugo Álv*", "1.00", "353"),
            CasoReal("Diego Ram* te envió un pago por S/ 10.5. El cód. de seguridad es: 356", "Diego Ram*", "10.50", "356"),
            CasoReal("Marta Rio* te envió un pago por S/ 1,250.5. El cód. de seguridad es: 120", "Marta Rio*", "1250.50", "120"),
            CasoReal("Marta Rio* te envió un pago por S/ 12,345.67. El cód. de seguridad es: 890", "Marta Rio*", "12345.67", "890")
        )

        for (caso in ejemplos) {
            val res = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = "Confirmación de Pago",
                texto = caso.texto,
                textoLargo = caso.texto
            )
            assertEquals(CategoriaReconocimiento.RECONOCIDA, res.categoria)
            assertEquals("YAPE_PAGO_CON_CODIGO_V1", res.esquemaId)
            assertEquals("Remitente para: ${caso.texto}", caso.remitente, res.remitente)
            assertEquals("Monto para: ${caso.texto}", caso.monto, res.monto)
            assertEquals("Codigo para: ${caso.texto}", caso.codigo, res.codigoSeguridad)
            assertEquals("Confirmación de Pago\n${caso.texto}", res.textoCrudo)
        }
    }

    @Test
    fun reconocePagoSinCodigoDeSeguridadYUsaElTextoMasCompleto() {
        val sinCodigoConPunto = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 1.",
            textoLargo = "Marta Rio* te envió un pago por S/ 1."
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, sinCodigoConPunto.categoria)
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", sinCodigoConPunto.esquemaId)
        assertEquals("Marta Rio*", sinCodigoConPunto.remitente)
        assertEquals("1.00", sinCodigoConPunto.monto)
        assertNull(sinCodigoConPunto.codigoSeguridad)

        val sinCodigoSinPunto = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 15",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, sinCodigoSinPunto.categoria)
        assertEquals("Marta Rio*", sinCodigoSinPunto.remitente)
        assertEquals("15.00", sinCodigoSinPunto.monto)
        assertNull(sinCodigoSinPunto.codigoSeguridad)

        // bigText mas completo que text
        val bigTextMasCompleto = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "María Núñez te envió un pago por S/ 88.50",
            textoLargo = "María Núñez te envió un pago por S/ 88.50. El cód. de seguridad es: 120"
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, bigTextMasCompleto.categoria)
        assertEquals("María Núñez", bigTextMasCompleto.remitente)
        assertEquals("88.50", bigTextMasCompleto.monto)
        assertEquals("120", bigTextMasCompleto.codigoSeguridad)

        // text mas completo que bigText
        val textMasCompleto = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "María Núñez te envió un pago por S/ 88.50. El cód. de seguridad es: 120",
            textoLargo = "María Núñez te envió un pago por S/ 88.50"
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, textMasCompleto.categoria)
        assertEquals("María Núñez", textMasCompleto.remitente)
        assertEquals("88.50", textMasCompleto.monto)
        assertEquals("120", textMasCompleto.codigoSeguridad)
    }

    @Test
    fun soportaTildesEnesMayusculasApostrofoGuionEspaciosYSaltosDeLinea() {
        val variantes = listOf(
            "ÁNGEL ÑAUP* te envió un pago por S/ 1,250.5. El cód. de seguridad es: 999" to "ÁNGEL ÑAUP*",
            "D'Angelo O'Connor-Ruiz* te envió un pago por S/ 20. El cód. de seguridad es: 007" to "D'Angelo O'Connor-Ruiz*",
            "Jean-Luc L’Étoile* te envió un pago por S/ 35.5. El cód. de seguridad es: 321" to "Jean-Luc L’Étoile*",
            "Ana María De La Cruz* te envió un pago por S/ 9.9. El cód. de seguridad es: 456" to "Ana María De La Cruz*",
            "   Marta   Rio*   te   envió   un   pago   por   S/   10.00.   El   cód.   de   seguridad   es:   264   " to "Marta Rio*"
        )
        for ((texto, esperado) in variantes) {
            val res = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = "Confirmación de Pago",
                texto = texto,
                textoLargo = null
            )
            assertEquals("Fallo para: $texto", CategoriaReconocimiento.RECONOCIDA, res.categoria)
            assertEquals(esperado, res.remitente)
        }

        val bigTextConSaltos = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Bodega 24H...",
            textoLargo = "Bodega 24H*\nte\u00A0envió un pago\r\npor S/.40.5.\nEl cód. de seguridad es: 007"
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, bigTextConSaltos.categoria)
        assertEquals("Bodega 24H*", bigTextConSaltos.remitente)
        assertEquals("40.50", bigTextConSaltos.monto)
        assertEquals("007", bigTextConSaltos.codigoSeguridad)
    }

    @Test
    fun rechazaMontosInvalidosNegativosAbsurdosOTituloComoRemitente() {
        val invalidos = listOf(
            "Marta Rio* te envió un pago por S/ 0. El cód. de seguridad es: 264",
            "Marta Rio* te envió un pago por S/ 0.00. El cód. de seguridad es: 264",
            "Marta Rio* te envió un pago por S/ 1.234. El cód. de seguridad es: 264",
            "Marta Rio* te envió un pago por S/ 1.234",
            "Marta Rio* te envió un pago por S/ -10.00. El cód. de seguridad es: 264",
            "Marta Rio* te envió un pago por S/ 10,000,000,000.00. El cód. de seguridad es: 264",
            "Marta Rio* te envió un pago por S/ 999999999999.99. El cód. de seguridad es: 264",
            "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: 12",
            "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: 1234",
            "te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
            "Confirmación de Pago te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
            "Confirmacion de Pago te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
            "Aprovecha 50% de descuento hoy"
        )

        for (texto in invalidos) {
            val res = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = "Confirmación de Pago",
                texto = texto,
                textoLargo = null
            )
            assertEquals("Debio ser PAQUETE_SIN_ESQUEMA para: $texto", CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, res.categoria)
            assertNull(res.esquemaId)
            assertNull(res.remitente)
            assertNull(res.monto)
            assertNull(res.codigoSeguridad)
            assertEquals("Confirmación de Pago\n$texto", res.textoCrudo)
        }

        val otroTitulo = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Yape!",
            texto = "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.NO_ES_PAGO, otroTitulo.categoria)
        assertNull(otroTitulo.remitente)
        assertNull(otroTitulo.monto)
    }

    @Test
    fun clasificaResumenDeGrupoVaciaYOtroPaquete() {
        val resumen = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = null,
            texto = null,
            textoLargo = null,
            esResumenDeGrupo = true
        )
        assertEquals(CategoriaReconocimiento.RESUMEN_DE_GRUPO, resumen.categoria)
        assertNull(resumen.esquemaId)

        val vacia = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = null,
            texto = "   ",
            textoLargo = " \n\t ",
            esResumenDeGrupo = false
        )
        assertEquals(CategoriaReconocimiento.VACIA, vacia.categoria)
        assertEquals("", vacia.textoCrudo)

        val otroPaquete = ReconocedorNotificaciones.reconocer(
            paquete = "com.whatsapp",
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.OTRO_PAQUETE, otroPaquete.categoria)
        assertNull(otroPaquete.esquemaId)
        assertNull(otroPaquete.remitente)
        assertNull(otroPaquete.monto)

        val paqueteNulo = ReconocedorNotificaciones.reconocer(
            paquete = null,
            titulo = "Confirmación de Pago",
            texto = "Texto",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.OTRO_PAQUETE, paqueteNulo.categoria)
    }

    @Test(timeout = 2000)
    fun toleraEntradasEnormes100KbControlesCharSequenceRotoYSinRetrocesoCatastrofico() {
        val cienKb = "Detalle extenso " + "A".repeat(102_400)
        val muyLargo = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Resumen corto",
            textoLargo = cienKb
        )
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, muyLargo.categoria)
        assertEquals("Confirmación de Pago\nResumen corto\n$cienKb", muyLargo.textoCrudo)

        // Entradas con caracteres de control (incluyendo NUL, BEL, ESC, DEL, C1)
        val conControles = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Marta\u0000Rio*\u0007\u001B te envió un pago por S/ 10.00\u007F\u0085\u009F",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, conControles.categoria)

        val soloControl = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = null,
            texto = "\u0000\u0007\u001B\u007F\u0085\u009F",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, soloControl.categoria)

        // Cadenas disenadas para provocar retroceso catastrofico en regex mal disenados
        val inicioMs = System.currentTimeMillis()
        val trampas = listOf(
            "A ".repeat(50_000) + "te envió un pago por S/ 10.00",
            "Marta Rio* te envió un pago por S/ " + "123,".repeat(25_000) + "X",
            "Marta Rio* te envió un pago por S/ " + "9".repeat(102_400) + "!",
            "Marta Rio* te envió un pago por S/ 10.00" + " ".repeat(102_400) + "X",
            "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: " + "1".repeat(102_400)
        )
        for (trampa in trampas) {
            val res = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = "Confirmación de Pago",
                texto = trampa,
                textoLargo = null
            )
            assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, res.categoria)
        }
        val duracionMs = System.currentTimeMillis() - inicioMs
        assertTrue("Posible retroceso catastrofico: tardo ${duracionMs}ms", duracionMs < 1500)

        val charSequenceRoto = object : CharSequence {
            override val length: Int = 4
            override fun get(index: Int): Char = 'a'
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = "aaaa"
            override fun toString(): String = throw IllegalStateException("toString roto")
        }
        val conError = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = charSequenceRoto,
            texto = "Juan Pérez te envió un pago por S/ 10.00. El cód. de seguridad es: 123",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, conError.categoria)
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", conError.esquemaId)
        assertEquals("Juan Pérez", conError.remitente)
        assertEquals("10.00", conError.monto)
        assertEquals("123", conError.codigoSeguridad)
        assertEquals("Juan Pérez te envió un pago por S/ 10.00. El cód. de seguridad es: 123", conError.textoCrudo)
    }

    @Test
    fun soportaEsquemasPersonalizadosSinCodigoYSinPatronTitulo() {
        val esquemaCustom = EsquemaNotificacion(
            id = "YAPE_CUSTOM_V1",
            descripcion = "Esquema personalizado sin codigo",
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            patronTitulo = null,
            patronTexto = Regex("^Pago de (?<remitente>.+?) monto S/ (?<monto>\\d+(?:\\.\\d{1,2})?)$"),
            validadoEl = "2026-11-30"
        )
        val reconocedor = ReconocedorNotificaciones(esquemas = listOf(esquemaCustom))
        val res = reconocedor.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = null,
            texto = "Pago de José Peña monto S/ 19.9",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, res.categoria)
        assertEquals("YAPE_CUSTOM_V1", res.esquemaId)
        assertEquals("José Peña", res.remitente)
        assertEquals("19.90", res.monto)
        assertNull(res.codigoSeguridad)
    }

    @Test
    fun reconocePagosDesdeOtraBilleteraConNombresYMontoNormalizado() {
        data class CasoOtraBilletera(
            val texto: String,
            val remitenteEsperado: String,
            val montoEsperado: String
        )

        val casos = listOf(
            CasoOtraBilletera("Yape! LUIS PEREZ te envió un pago por S/ 0.5", "LUIS PEREZ", "0.50"),
            CasoOtraBilletera("Yape! LUIS PEREZ te envió un pago por S/ 7", "LUIS PEREZ", "7.00"),
            CasoOtraBilletera("Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 15", "MARTA SOFIA RIOS CALLE", "15.00"),
            CasoOtraBilletera("Yape! MARTA SOFIA RIOS CALLE HUAMAN te envió un pago por S/ 450", "MARTA SOFIA RIOS CALLE HUAMAN", "450.00"),
            CasoOtraBilletera("Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5", "MARTA SOFIA RIOS CALLE", "19.50"),
            CasoOtraBilletera("Yape! Marta Sofia Rios Calle te envió un pago por S/ 2.75", "Marta Sofia Rios Calle", "2.75"),
            CasoOtraBilletera("Yape! MARÍA ÁNGELA ÑAUPARI PÉREZ te envió un pago por S/ 10.25", "MARÍA ÁNGELA ÑAUPARI PÉREZ", "10.25"),
            CasoOtraBilletera("Yape! José Peña te envió un pago por S/ 1,250.50", "José Peña", "1250.50"),
            CasoOtraBilletera("Yape! CARLOS ALBERTO PEREZ GOMEZ te envió un pago por S/ 9999999999.99", "CARLOS ALBERTO PEREZ GOMEZ", "9999999999.99"),
            CasoOtraBilletera("Yape!   MARTA   SOFIA   RIOS   te   envió   un   pago   por   S/   19.5\n", "MARTA SOFIA RIOS", "19.50"),
            CasoOtraBilletera("Yape! JUAN TE ENVIÓ PEREZ te envió un pago por S/ 19.5", "JUAN TE ENVIÓ PEREZ", "19.50"),
            CasoOtraBilletera("Yape! BODEGA S/N te envió un pago por S/ 19.5", "BODEGA S/N", "19.50"),
            CasoOtraBilletera("Yape! TIENDA S/ A te envió un pago por S/ 19.5", "TIENDA S/ A", "19.50")
        )

        for (caso in casos) {
            val res = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = "Confirmación de Pago",
                texto = caso.texto,
                textoLargo = caso.texto
            )
            assertEquals("Debe reconocer: ${caso.texto}", CategoriaReconocimiento.RECONOCIDA, res.categoria)
            assertEquals("YAPE_PAGO_OTRA_BILLETERA_V1", res.esquemaId)
            assertEquals(caso.remitenteEsperado, res.remitente)
            assertEquals(caso.montoEsperado, res.monto)
            assertNull(res.codigoSeguridad)
        }
    }

    @Test
    fun rechazaOtraBilleteraInvalidaYMantieneConfirmacionDesconocidaComoSinEsquema() {
        // Sin prefijo Yape! no encaja en YAPE_PAGO_OTRA_BILLETERA_V1
        val soloOtraBilletera = ReconocedorNotificaciones(
            esquemas = listOf(CatalogoEsquemas.YAPE_PAGO_OTRA_BILLETERA_V1)
        )
        val sinPrefijo = soloOtraBilletera.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, sinPrefijo.categoria)

        // Punto final extra, prefijo Yape! no literal, monto 0, 0.00, 3 decimales, negativos y texto desconocido
        val invalidos = listOf(
            "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5.",
            "yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5",
            "YAPE! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5",
            "¡Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5",
            "Yape ! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5",
            "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
            "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 0",
            "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 0.00",
            "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 1.234",
            "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ -10.00",
            "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 10000000000.00",
            "Formato desconocido de pago"
        )
        for (texto in invalidos) {
            val res = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = "Confirmación de Pago",
                texto = texto,
                textoLargo = texto
            )
            assertEquals("Debe ser PAQUETE_SIN_ESQUEMA para: $texto", CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, res.categoria)
            assertNull(res.esquemaId)
            assertNull(res.remitente)
            assertNull(res.monto)
        }
    }

    @Test
    fun clasificaPromocionesYTextosConTituloDistintoComoNoEsPago() {
        val promociones = listOf(
            "Tu Claro se yapea" to "Recarga hoy y gana hasta S/ 3,000 con la ruleta 🎉",
            "Buen Provecho llegó a Promos" to "Disfruta combos desde S/ 12.90 pagando con Yape 🍔",
            "Envía platita y GANA" to "Participa por premios de S/ 500 cada semana 💸",
            "Promos exclusivas para ti" to "Aprovecha 40% de descuento hasta S/ 50.00 en tiendas seleccionadas"
        )
        for ((titulo, texto) in promociones) {
            val res = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = titulo,
                texto = texto,
                textoLargo = texto
            )
            assertEquals("Debe ser NO_ES_PAGO para titulo '$titulo'", CategoriaReconocimiento.NO_ES_PAGO, res.categoria)
            assertNull(res.esquemaId)
            assertNull(res.remitente)
            assertNull(res.monto)
        }

        val textosDePagoConOtroTitulo = listOf(
            "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
            "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5"
        )
        for (texto in textosDePagoConOtroTitulo) {
            val res = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = "Aviso de Yape",
                texto = texto,
                textoLargo = texto
            )
            assertEquals(CategoriaReconocimiento.NO_ES_PAGO, res.categoria)
            assertNull(res.remitente)
            assertNull(res.monto)
        }
    }

    @Test(timeout = 2000)
    fun otraBilleteraSinRetrocesoCatastrofico() {
        val inicioMs = System.currentTimeMillis()
        val trampas = listOf(
            "Yape! " + "A ".repeat(50_000) + "te envió un pago por S/ 10.00!",
            "Yape! " + "te envió S/ ".repeat(10_000) + "X",
            "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ " + "123,".repeat(25_000) + "X",
            "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ " + "9".repeat(102_400) + "."
        )
        for (trampa in trampas) {
            val res = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = "Confirmación de Pago",
                texto = trampa,
                textoLargo = null
            )
            assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, res.categoria)
        }
        val duracionMs = System.currentTimeMillis() - inicioMs
        assertTrue("Posible retroceso catastrofico: tardo ${duracionMs}ms", duracionMs < 1500)
    }

    @Test
    fun ordenDeCatalogoNoConfundeEsquemasYConservaPagosConTituloNuloOVacio() {
        // Texto con codigo nunca cae en otra billetera y texto de otra billetera nunca cae en con codigo
        val conCodigo = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, conCodigo.categoria)
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", conCodigo.esquemaId)

        val otraBilletera = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, otraBilletera.categoria)
        assertEquals("YAPE_PAGO_OTRA_BILLETERA_V1", otraBilletera.esquemaId)

        // Titulo nulo o vacio con texto de pago valido -> RECONOCIDA (conservador para no perder pagos)
        val titulosAusentes = listOf<CharSequence?>(null, "", "   ")
        for (tituloAusente in titulosAusentes) {
            val resCod = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = tituloAusente,
                texto = "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
                textoLargo = null
            )
            assertEquals(CategoriaReconocimiento.RECONOCIDA, resCod.categoria)
            assertEquals("YAPE_PAGO_CON_CODIGO_V1", resCod.esquemaId)
            assertEquals("Marta Rio*", resCod.remitente)
            assertEquals("10.00", resCod.monto)
            assertEquals("264", resCod.codigoSeguridad)

            val resOtra = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = tituloAusente,
                texto = "Yape! MARTA SOFIA RIOS CALLE te envió un pago por S/ 19.5",
                textoLargo = null
            )
            assertEquals(CategoriaReconocimiento.RECONOCIDA, resOtra.categoria)
            assertEquals("YAPE_PAGO_OTRA_BILLETERA_V1", resOtra.esquemaId)
            assertEquals("MARTA SOFIA RIOS CALLE", resOtra.remitente)
            assertEquals("19.50", resOtra.monto)

            val resDesconocido = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = tituloAusente,
                texto = "Texto de pago desconocido",
                textoLargo = null
            )
            assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, resDesconocido.categoria)
        }

        // Variantes validas del titulo Confirmación de Pago (con/sin tilde, mayusculas/minusculas, recortado)
        val titulosConfirmacion = listOf(
            "Confirmación de Pago",
            "Confirmacion de Pago",
            "CONFIRMACIÓN DE PAGO",
            "  confirmacion de pago  ",
            "\nConfirmación de Pago\t"
        )
        for (tituloValido in titulosConfirmacion) {
            val reconocida = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = tituloValido,
                texto = "Yape! LUIS PEREZ te envió un pago por S/ 7",
                textoLargo = null
            )
            assertEquals(CategoriaReconocimiento.RECONOCIDA, reconocida.categoria)

            val sinEsquema = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = tituloValido,
                texto = "Mensaje sin esquema",
                textoLargo = null
            )
            assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, sinEsquema.categoria)
        }
    }

    @Test
    fun reconoceRemitentesConCaracteresSustituidosSinAlterarElValor() {
        data class CasoSustitucion(
            val texto: String,
            val esquemaEsperado: String,
            val remitenteEsperado: String,
            val montoEsperado: String,
            val codigoEsperado: String?
        )

        val casos = listOf(
            CasoSustitucion(
                texto = "JUAN CARLOS PEREZ MU#OZ te envió un pago por S/ 8. El cód. de seguridad es: 123",
                esquemaEsperado = "YAPE_PAGO_CON_CODIGO_V1",
                remitenteEsperado = "JUAN CARLOS PEREZ MU#OZ",
                montoEsperado = "8.00",
                codigoEsperado = "123"
            ),
            CasoSustitucion(
                texto = "MARIA ELENA PE?A te envió un pago por S/ 8.00. El cód. de seguridad es: 456",
                esquemaEsperado = "YAPE_PAGO_CON_CODIGO_V1",
                remitenteEsperado = "MARIA ELENA PE?A",
                montoEsperado = "8.00",
                codigoEsperado = "456"
            ),
            CasoSustitucion(
                texto = "CARLOS NU\uFFFDEZ te envió un pago por S/ 1,250.50",
                esquemaEsperado = "YAPE_PAGO_CON_CODIGO_V1",
                remitenteEsperado = "CARLOS NU\uFFFDEZ",
                montoEsperado = "1250.50",
                codigoEsperado = null
            ),
            CasoSustitucion(
                texto = "Yape! JUAN CARLOS PEREZ MU#OZ te envió un pago por S/ 8",
                esquemaEsperado = "YAPE_PAGO_OTRA_BILLETERA_V1",
                remitenteEsperado = "JUAN CARLOS PEREZ MU#OZ",
                montoEsperado = "8.00",
                codigoEsperado = null
            ),
            CasoSustitucion(
                texto = "Yape! MARIA ELENA PE?A te envió un pago por S/ 8.00",
                esquemaEsperado = "YAPE_PAGO_OTRA_BILLETERA_V1",
                remitenteEsperado = "MARIA ELENA PE?A",
                montoEsperado = "8.00",
                codigoEsperado = null
            ),
            CasoSustitucion(
                texto = "Yape! CARLOS NU\uFFFDEZ te envió un pago por S/ 1,250.50",
                esquemaEsperado = "YAPE_PAGO_OTRA_BILLETERA_V1",
                remitenteEsperado = "CARLOS NU\uFFFDEZ",
                montoEsperado = "1250.50",
                codigoEsperado = null
            )
        )

        for (caso in casos) {
            val res = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = "Confirmación de Pago",
                texto = caso.texto,
                textoLargo = caso.texto
            )
            assertEquals("Debe reconocer: ${caso.texto}", CategoriaReconocimiento.RECONOCIDA, res.categoria)
            assertEquals(caso.esquemaEsperado, res.esquemaId)
            assertEquals(caso.remitenteEsperado, res.remitente)
            assertEquals(caso.montoEsperado, res.monto)
            assertEquals(caso.codigoEsperado, res.codigoSeguridad)
        }
    }

    @Test
    fun rechazaRemitenteQueEmpiezaConCaracterDeSustitucion() {
        val invalidos = listOf(
            "#UAN PEREZ te envió un pago por S/ 8. El cód. de seguridad es: 123",
            "Yape! #UAN PEREZ te envió un pago por S/ 8.00",
            "?ARIA LOPEZ te envió un pago por S/ 8.00",
            "Yape! \uFFFDCARLOS RIOS te envió un pago por S/ 1,250.50"
        )

        for (texto in invalidos) {
            val res = ReconocedorNotificaciones.reconocer(
                paquete = CatalogoEsquemas.PAQUETE_YAPE,
                titulo = "Confirmación de Pago",
                texto = texto,
                textoLargo = null
            )
            assertEquals("Debio ser PAQUETE_SIN_ESQUEMA para: $texto", CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, res.categoria)
            assertNull(res.esquemaId)
            assertNull(res.remitente)
            assertNull(res.monto)
            assertNull(res.codigoSeguridad)
        }
    }
}
