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
    fun formatPostTimeLimaIsoConvierteAZonaLima() {
        val epochMs = Instant.parse("2026-11-27T15:05:30Z").toEpochMilli()
        assertEquals(
            "2026-11-27T10:05:30-05:00",
            NotificationLogFormatter.formatPostTimeLimaIso(epochMs)
        )
    }

    @Test
    fun formatCharSequenceManejaNulosSaltosDeLineaYTildesYSoles() {
        assertEquals("<null>", NotificationLogFormatter.formatCharSequence(null))

        val customCharSeq: CharSequence = StringBuilder("María José\nte envió S/ 1,250.50\r\n¡Yapeo exitoso!")
        assertEquals(
            "María José\\nte envió S/ 1,250.50\\r\\n¡Yapeo exitoso!",
            NotificationLogFormatter.formatCharSequence(customCharSeq)
        )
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
