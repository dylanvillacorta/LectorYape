package com.dylanvillacorta.lectoryape.listener

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationLogFormatterTest {

    @Test
    fun resolveLogPolicyRespetaYapeShellYPrivacidad() {
        val yape = "com.bcp.innovacxion.yapeapp"

        assertEquals(
            LogPolicy.FULL,
            NotificationLogFormatter.resolveLogPolicy(yape, yape, allowShell = false, logOtherPackages = false)
        )
        assertEquals(
            LogPolicy.FULL,
            NotificationLogFormatter.resolveLogPolicy("com.android.shell", yape, allowShell = true, logOtherPackages = true)
        )
        assertEquals(
            LogPolicy.IGNORE,
            NotificationLogFormatter.resolveLogPolicy("com.android.shell", yape, allowShell = false, logOtherPackages = false)
        )
        assertEquals(
            LogPolicy.SUMMARY_ONLY,
            NotificationLogFormatter.resolveLogPolicy("com.whatsapp", yape, allowShell = true, logOtherPackages = true)
        )
        assertEquals(
            LogPolicy.IGNORE,
            NotificationLogFormatter.resolveLogPolicy("com.whatsapp", yape, allowShell = false, logOtherPackages = false)
        )
        assertEquals(
            LogPolicy.SUMMARY_ONLY,
            NotificationLogFormatter.resolveLogPolicy(null, yape, allowShell = true, logOtherPackages = true)
        )
    }

    @Test
    fun formatPostTimeLimaIsoConvierteAZonaLimaConValorFijo() {
        val epochMs = Instant.parse("2026-11-27T15:05:30Z").toEpochMilli()
        assertEquals(1795791930000L, epochMs)
        assertEquals(
            "2026-11-27T10:05:30-05:00",
            NotificationLogFormatter.formatPostTimeLimaIso(1795791930000L)
        )

        // Medianoche UTC corresponde a las 19:00 del dia anterior en America/Lima (-05:00).
        val medianocheUtcMs = Instant.parse("2026-03-01T00:15:05.250Z").toEpochMilli()
        assertEquals(
            "2026-02-28T19:15:05.25-05:00",
            NotificationLogFormatter.formatPostTimeLimaIso(medianocheUtcMs)
        )
    }

    @Test
    fun formatCharSequenceManejaNulosSaltosDeLineaTildesYSolesYExcepciones() {
        assertEquals("<null>", NotificationLogFormatter.formatCharSequence(null))

        val customCharSeq: CharSequence = StringBuilder("María José\nte envió S/ 1,250.50\r\n¡Yapeo exitoso!")
        assertEquals(
            "María José\\nte envió S/ 1,250.50\\r\\n¡Yapeo exitoso!",
            NotificationLogFormatter.formatCharSequence(customCharSeq)
        )

        val brokenCharSeq = object : CharSequence {
            override val length: Int get() = 1
            override fun get(index: Int): Char = 'a'
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = "a"
            override fun toString(): String = throw IllegalStateException("span roto")
        }
        val formattedBroken = NotificationLogFormatter.formatCharSequence(brokenCharSeq)
        assertTrue(formattedBroken.contains("error al leer"))
        assertTrue(formattedBroken.contains("IllegalStateException"))
    }

    @Test
    fun formatExtraValueManejaMapsCiclosProfundidadYExcepciones() {
        val nested = mapOf(
            "claveB" to 42,
            "claveA" to "S/ 10.00"
        )
        val (mapType, mapFormatted) = NotificationLogFormatter.formatExtraValue(nested)
        assertTrue(mapFormatted.contains("claveA (String)=S/ 10.00"))
        assertTrue(mapFormatted.contains("claveB (Integer)=42"))
        assertTrue(mapType.isNotBlank())

        val cyclicList = mutableListOf<Any?>("inicio")
        cyclicList.add(cyclicList)
        val (_, cyclicFormatted) = NotificationLogFormatter.formatExtraValue(cyclicList)
        assertTrue(cyclicFormatted.contains("<referencia circular>"))

        val brokenExtra = object {
            override fun toString(): String = throw UnsupportedOperationException("parcelable roto")
        }
        val (_, brokenFormatted) = NotificationLogFormatter.formatExtraValue(brokenExtra)
        assertTrue(brokenFormatted.contains("UnsupportedOperationException"))
    }

    @Test
    fun splitForLogcatParteLineasLargasSinPerderDatosNiPartirSurrogados() {
        val shortLine = "linea corta con S/ 15.00"
        assertEquals(listOf(shortLine), NotificationLogFormatter.splitForLogcat(shortLine))

        val longText = buildString {
            repeat(600) { idx ->
                append("Pago #$idx de Sofía Núñez por S/ 12.50 😀 ")
            }
        }
        val parts = NotificationLogFormatter.splitForLogcat(longText, maxLineLength = 200)
        assertTrue(parts.size > 1)
        parts.forEach { part ->
            assertTrue("Excede caracteres: ${part.length}", part.length <= 200)
            assertTrue("Excede bytes UTF-8", part.toByteArray(Charsets.UTF_8).size <= 200)
            // Verifica que no haya surrogados huerfanos al inicio o final
            assertFalse(Character.isHighSurrogate(part.last()))
        }
        val reconstructed = parts.joinToString(separator = "") { part ->
            part.replaceFirst(Regex("^\\[\\d+/\\d+] "), "")
        }
        assertEquals(longText, reconstructed)
    }

    @Test
    fun formatFullNotificationParteLineasLargasDeTextoCrudo() {
        val epochMs = 1795791930000L
        val bigTextLargo = "Detalle largo: " + "Yapeo S/ 50.00 de José Peña. ".repeat(300)
        val record = NotificationLogRecord(
            packageName = "com.bcp.innovacxion.yapeapp",
            key = "k1",
            id = 1,
            tag = null,
            postTimeMs = epochMs,
            isOngoing = false,
            flags = 0,
            category = null,
            isClearable = true,
            visibility = 0,
            title = "Yape!",
            text = "Resumen",
            bigText = bigTextLargo,
            subText = null,
            textLines = null,
            infoText = null,
            hasPublicVersion = false,
            publicTitle = null,
            publicText = null,
            extras = mapOf("android.bigText" to bigTextLargo)
        )

        val lines = NotificationLogFormatter.formatFullNotification(record)
        assertTrue(lines.size > 20)
        lines.forEach { line ->
            assertTrue(line.length <= NotificationLogFormatter.MAX_LOG_LINE_LENGTH)
            assertTrue(line.toByteArray(Charsets.UTF_8).size <= NotificationLogFormatter.MAX_LOG_LINE_LENGTH)
        }
        val joinedWithoutPrefixes = lines.joinToString("") { line ->
            line.replaceFirst(Regex("^\\[\\d+/\\d+] "), "")
        }
        assertTrue(joinedWithoutPrefixes.contains("bigText=$bigTextLargo"))
        assertTrue(joinedWithoutPrefixes.contains("extra[android.bigText] (String) = $bigTextLargo"))
    }

    @Test
    fun formatExtraValueManejaArraysYTiposPrimitivos() {
        val charSeqArray: Array<CharSequence?> = arrayOf("Línea 1\n", null, StringBuilder("S/ 25.00"))
        val (typeCharArr, valCharArr) = NotificationLogFormatter.formatExtraValue(charSeqArray)
        assertEquals("Array<CharSequence>", typeCharArr)
        assertEquals("[Línea 1\\n, <null>, S/ 25.00]", valCharArr)

        val (typeIntArr, valIntArr) = NotificationLogFormatter.formatExtraValue(intArrayOf(1, 2, 3))
        assertEquals("IntArray", typeIntArr)
        assertEquals("[1, 2, 3]", valIntArr)

        val (typeBoolArr, valBoolArr) = NotificationLogFormatter.formatExtraValue(booleanArrayOf(true, false))
        assertEquals("BooleanArray", typeBoolArr)
        assertEquals("[true, false]", valBoolArr)

        val (typeByteArr, valByteArr) = NotificationLogFormatter.formatExtraValue(byteArrayOf(0x0a, 0xff.toByte()))
        assertEquals("ByteArray", typeByteArr)
        assertEquals("[0a, ff]", valByteArr)
    }

    @Test
    fun formatFullNotificationIncluyeTodosLosCamposYExtras() {
        val epochMs = Instant.parse("2026-11-27T15:05:30Z").toEpochMilli()
        val record = NotificationLogRecord(
            packageName = "com.bcp.innovacxion.yapeapp",
            key = "0|com.bcp.innovacxion.yapeapp|101|tag1|1000",
            id = 101,
            tag = "tag1",
            postTimeMs = epochMs,
            isOngoing = false,
            flags = 16,
            category = "msg",
            isClearable = true,
            visibility = 1,
            title = "Yape!",
            text = StringBuilder("Óscar Núñez te envió\nun pago por S/ 45.90"),
            bigText = "Óscar Núñez te envió un pago por S/ 45.90\nConcepto: almuerzo",
            subText = null,
            textLines = listOf("Línea A", null, "S/ 45.90"),
            infoText = null,
            hasPublicVersion = true,
            publicTitle = "Yape",
            publicText = "Tienes un nuevo yapeo",
            extras = mapOf(
                "android.title" to "Yape!",
                "android.textLines" to arrayOf<CharSequence>("Uno", "Dos"),
                "custom.null" to null
            )
        )

        val lines = NotificationLogFormatter.formatFullNotification(record)
        val joined = lines.joinToString("\n")

        assertTrue(joined.contains("paquete=com.bcp.innovacxion.yapeapp"))
        assertTrue(joined.contains("key=0|com.bcp.innovacxion.yapeapp|101|tag1|1000"))
        assertTrue(joined.contains("postTimeMs=$epochMs"))
        assertTrue(joined.contains("postTimeLima=2026-11-27T10:05:30-05:00"))
        assertTrue(joined.contains("isOngoing=false"))
        assertTrue(joined.contains("flags=16"))
        assertTrue(joined.contains("categoria=msg"))
        assertTrue(joined.contains("isClearable=true"))
        assertTrue(joined.contains("visibilidad=1"))
        assertTrue(joined.contains("titulo=Yape!"))
        assertTrue(joined.contains("texto=Óscar Núñez te envió\\nun pago por S/ 45.90"))
        assertTrue(joined.contains("bigText=Óscar Núñez te envió un pago por S/ 45.90\\nConcepto: almuerzo"))
        assertTrue(joined.contains("subText=<null>"))
        assertTrue(joined.contains("textLines=[Línea A, <null>, S/ 45.90]"))
        assertTrue(joined.contains("publicVersionPresente=true"))
        assertTrue(joined.contains("publicTitulo=Yape"))
        assertTrue(joined.contains("publicTexto=Tienes un nuevo yapeo"))
        assertTrue(joined.contains("extra[android.textLines] (Array<CharSequence>) = [Uno, Dos]"))
        assertTrue(joined.contains("extra[custom.null] (null) = <null>"))
    }

    @Test
    fun formatOtherPackageSummaryNoIncluyeTituloNiTextoNiExtras() {
        val epochMs = Instant.parse("2026-11-27T15:05:30Z").toEpochMilli()
        val summary = NotificationLogFormatter.formatOtherPackageSummary(
            packageName = "com.whatsapp",
            postTimeMs = epochMs
        )
        assertTrue(summary.contains("paquete=com.whatsapp"))
        assertTrue(summary.contains("postTimeMs=$epochMs"))
        assertTrue(summary.contains("postTimeLima=2026-11-27T10:05:30-05:00"))
        assertFalse(summary.contains("titulo"))
        assertFalse(summary.contains("texto"))
        assertFalse(summary.contains("extra"))
    }
}
