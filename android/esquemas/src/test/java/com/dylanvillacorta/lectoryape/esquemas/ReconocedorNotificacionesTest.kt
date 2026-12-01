package com.dylanvillacorta.lectoryape.esquemas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReconocedorNotificacionesTest {

    @Test
    fun catalogoContienePaqueteYapeYEsquemaValidado() {
        assertEquals("com.bcp.innovacxion.yapeapp", CatalogoEsquemas.PAQUETE_YAPE)
        assertEquals(1, CatalogoEsquemas.ESQUEMAS.size)
        val esquema = CatalogoEsquemas.ESQUEMAS.first()
        assertEquals("YAPE_PAGO_CON_CODIGO_V1", esquema.id)
        assertEquals(CatalogoEsquemas.PAQUETE_YAPE, esquema.paquete)
        assertEquals("2026-11-30", esquema.validadoEl)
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
            CasoReal("Diego Ram* te envió un pago por S/ 10.5. El cód. de seguridad es: 356", "Diego Ram*", "10.50", "356")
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
    fun normalizaMontosTildesMilesYPrefiereBigText() {
        val mayusculaAcentuada = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "ÁNGEL ÑAUP* te envió un pago por S/ 1,250.5. El cód. de seguridad es: 999",
            textoLargo = "ÁNGEL ÑAUP* te envió un pago por S/ 1,250.5. El cód. de seguridad es: 999"
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, mayusculaAcentuada.categoria)
        assertEquals("ÁNGEL ÑAUP*", mayusculaAcentuada.remitente)
        assertEquals("1250.50", mayusculaAcentuada.monto)
        assertEquals("999", mayusculaAcentuada.codigoSeguridad)

        val conBigText = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "María Núñez...",
            textoLargo = "María Núñez te envió un pago por S/ 88.50. El cód. de seguridad es: 120"
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, conBigText.categoria)
        assertEquals("María Núñez", conBigText.remitente)
        assertEquals("88.50", conBigText.monto)
        assertEquals("120", conBigText.codigoSeguridad)
        assertEquals(
            "Confirmación de Pago\nMaría Núñez...\nMaría Núñez te envió un pago por S/ 88.50. El cód. de seguridad es: 120",
            conBigText.textoCrudo
        )

        val bodegaConDigitos = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Bodega 24H te envió un pago por S/.40.5. El cód. de seguridad es: 007",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.RECONOCIDA, bodegaConDigitos.categoria)
        assertEquals("Bodega 24H", bodegaConDigitos.remitente)
        assertEquals("40.50", bodegaConDigitos.monto)
        assertEquals("007", bodegaConDigitos.codigoSeguridad)
    }

    @Test
    fun clasificaPaqueteSinEsquemaPreservandoTextoCrudo() {
        val sinCodigoSeguridad = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 15.",
            textoLargo = "Marta Rio* te envió un pago por S/ 15."
        )
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, sinCodigoSeguridad.categoria)
        assertNull(sinCodigoSeguridad.esquemaId)
        assertNull(sinCodigoSeguridad.remitente)
        assertNull(sinCodigoSeguridad.monto)
        assertNull(sinCodigoSeguridad.codigoSeguridad)
        assertEquals("Confirmación de Pago\nMarta Rio* te envió un pago por S/ 15.", sinCodigoSeguridad.textoCrudo)

        val otroTitulo = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Yape!",
            texto = "Marta Rio* te envió un pago por S/ 10.00. El cód. de seguridad es: 264",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, otroTitulo.categoria)
        assertNull(otroTitulo.remitente)
        assertNull(otroTitulo.monto)

        val tresDecimales = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 10.123. El cód. de seguridad es: 264",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, tresDecimales.categoria)
        assertNull(tresDecimales.remitente)
        assertNull(tresDecimales.monto)

        val montoCero = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Marta Rio* te envió un pago por S/ 0. El cód. de seguridad es: 264",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, montoCero.categoria)
        assertNull(montoCero.remitente)
        assertNull(montoCero.monto)

        val promo = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Aprovecha 50% de descuento hoy",
            textoLargo = null
        )
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, promo.categoria)
        assertEquals("Confirmación de Pago\nAprovecha 50% de descuento hoy", promo.textoCrudo)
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
            textoLargo = null,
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

    @Test
    fun toleraEntradasMuyLargasYCharSequenceDefectuoso() {
        val textoLargo = "Detalle extenso " + "A".repeat(12_000)
        val muyLargo = ReconocedorNotificaciones.reconocer(
            paquete = CatalogoEsquemas.PAQUETE_YAPE,
            titulo = "Confirmación de Pago",
            texto = "Resumen corto",
            textoLargo = textoLargo
        )
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, muyLargo.categoria)
        assertEquals("Confirmación de Pago\nResumen corto\n$textoLargo", muyLargo.textoCrudo)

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
        assertEquals(CategoriaReconocimiento.PAQUETE_SIN_ESQUEMA, conError.categoria)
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
}
